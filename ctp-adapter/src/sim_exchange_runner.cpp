#include "ctp_log.h"
#include "sim_exchange.h"
#include "u50_replay.h"

#include <chrono>
#include <cmath>
#include <cstdlib>
#include <iostream>
#include <random>
#include <string>
#include <thread>
#include <vector>

using namespace qf;

int main(int argc, char** argv) {
    qf::log::init("sim-exchange-runner");
    int seconds = 3600;
    int intervalMs = 100;
    int orderInterval = 5;
    std::string instrument = "au2612";
    std::string replayPath;
    std::uint64_t seed = 42;
    double jitterTicks = 0.5;
    double basePrice = 873.86;
    bool emitTicks = false;

    for (int i = 1; i < argc; i++) {
        std::string arg = argv[i];
        auto next = [&]() -> std::string {
            if (i + 1 >= argc) throw std::runtime_error("missing value for " + arg);
            return argv[++i];
        };
        if (arg == "--seconds") seconds = std::stoi(next());
        else if (arg == "--interval-ms") intervalMs = std::stoi(next());
        else if (arg == "--order-interval") orderInterval = std::stoi(next());
        else if (arg == "--instrument") instrument = next();
        else if (arg == "--replay") replayPath = next();
        else if (arg == "--seed") seed = std::stoull(next());
        else if (arg == "--jitter") jitterTicks = std::stod(next());
        else if (arg == "--base") basePrice = std::stod(next());
        else if (arg == "--emit-ticks") emitTicks = true;
        else if (arg == "--help" || arg == "-h") {
            std::cout << "usage: qf-sim-long [--seconds 3600] [--interval-ms 100] "
                         "[--order-interval 5] [--instrument au2612] [--replay file] "
                         "[--seed 42] [--jitter 0.5] [--base 873.86] [--emit-ticks]\n";
            return 0;
        }
    }

    SimExchangeConfig config;
    config.seed = seed;
    config.jitterTicks = jitterTicks;
    config.latencyP50Ms = 2;
    config.latencyP99Ms = 15;
    SimulatedExchangeSession session(config);
    session.setReportHandler([](const OrderReport& report) {
        qf::log::info("ctp.order.report", {
            {"message", "simulated order report"},
            {"client_order_id", report.clientOrderId},
            {"instrument_id", report.instrumentId},
            {"status", report.status},
            {"filled_quantity", report.filledQty},
            {"remaining_quantity", report.remainingQty},
            {"avg_price", report.avgPrice},
            {"reason", report.reason},
        });
    });
    if (!session.login() || !session.subscribe({instrument})) {
        qf::log::error("ctp.session.login_failed",
            {{"message", "simulated login or subscribe failed"}});
        return 1;
    }

    std::vector<Tick> replay;
    if (!replayPath.empty()) {
        auto stats = U50CsvReplay::Stats{};
        replay = U50CsvReplay::load(replayPath, {instrument}, 100000, &stats);
        qf::log::info("ctp.md.replay_loaded", {
            {"message", "replay loaded"},
            {"rows", stats.rows},
            {"loaded", replay.size()},
            {"malformed", stats.malformed}});
    }

    std::mt19937_64 rng(seed);
    std::normal_distribution<double> walk(0.0, 0.01);
    std::uniform_int_distribution<int> qty(5, 50);
    double price = basePrice;
    std::uint64_t orderId = 1;
    long ticks = 0;
    long orders = 0;
    long fills = 0;
    const auto start = std::chrono::steady_clock::now();
    const auto deadline = start + std::chrono::seconds(seconds);
    auto nextOrder = start;
    auto nextStats = start + std::chrono::seconds(10);

    while (std::chrono::steady_clock::now() < deadline) {
        Tick tick;
        if (!replay.empty()) {
            tick = replay[ticks % replay.size()];
        } else {
            price += walk(rng);
            price = std::round(price / 0.02) * 0.02;
            tick.instrumentId = instrument;
            tick.bidPrice = price - 0.02;
            tick.bidQty = qty(rng);
            tick.askPrice = price + 0.02;
            tick.askQty = qty(rng);
            tick.lastPrice = price;
            tick.volume = 1000;
            tick.timestampNanos = static_cast<std::uint64_t>(ticks);
        }
        session.feedTick(tick);
        if (emitTicks) {
            qf::log::info("ctp.md.tick", {
                {"message", "simulated tick"},
                {"instrument_id", tick.instrumentId},
                {"last_price", tick.lastPrice},
                {"bid_price", tick.bidPrice},
                {"ask_price", tick.askPrice},
                {"bid_quantity", tick.bidQty},
                {"ask_quantity", tick.askQty},
                {"volume", tick.volume}});
        }
        ticks++;

        const auto now = std::chrono::steady_clock::now();
        if (now >= nextOrder) {
            OrderRequest order;
            order.clientOrderId = orderId++;
            order.instrumentId = instrument;
            const bool buy = orderId % 2 == 0;
            order.side = buy ? Side::BUY : Side::SELL;
            order.price = buy ? tick.askPrice : tick.bidPrice;
            order.qty = 1;
            order.timeInForce = "DAY";
            session.placeOrder(order);
            orders++;
            nextOrder = now + std::chrono::seconds(std::max(1, orderInterval));
        }
        session.poll();
        if (now >= nextStats) {
            auto account = session.queryAccount();
            auto positions = session.queryPositions();
            qf::log::info("ctp.system.stats", {
                {"message", "simulation stats"},
                {"seconds", std::chrono::duration_cast<std::chrono::seconds>(now - start).count()},
                {"ticks", ticks},
                {"orders", orders},
                {"balance", account.balance},
                {"available", account.available},
                {"margin", account.margin},
                {"positions", positions.size()}});
            nextStats = now + std::chrono::seconds(10);
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(intervalMs));
    }

    auto account = session.queryAccount();
    qf::log::info("ctp.system.done", {
        {"message", "simulation done"},
        {"seconds", seconds},
        {"ticks", ticks},
        {"orders", orders},
        {"balance", account.balance},
        {"available", account.available},
        {"margin", account.margin},
        {"fees", account.commission}});
    return 0;
}
