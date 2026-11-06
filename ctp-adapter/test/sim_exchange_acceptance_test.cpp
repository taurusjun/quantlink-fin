#include "sim_exchange.h"

#include <cassert>
#include <chrono>
#include <cmath>
#include <functional>
#include <iostream>
#include <string>
#include <thread>
#include <vector>

using namespace qf;

namespace {

int failures = 0;

void check(bool condition, const std::string& message) {
    if (!condition) {
        std::cerr << "  FAIL: " << message << "\n";
        failures++;
    }
}

struct Harness {
    SimulatedExchangeSession session;
    std::vector<OrderReport> reports;

    explicit Harness(SimExchangeConfig config) : session(config) {
        session.setReportHandler([this](const OrderReport& report) {
            reports.push_back(report);
        });
        if (!session.login()) {
            check(false, "login");
        }
        if (!session.subscribe({"au2612"})) {
            check(false, "subscribe");
        }
    }

    void feed(double bid, int bidQty, double ask, int askQty) {
        Tick tick;
        tick.instrumentId = "au2612";
        tick.bidPrice = bid;
        tick.bidQty = bidQty;
        tick.askPrice = ask;
        tick.askQty = askQty;
        tick.lastPrice = (bid + ask) / 2.0;
        tick.timestampNanos++;
        session.feedTick(tick);
    }

    bool waitFor(size_t count, int ms) {
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(ms);
        while (std::chrono::steady_clock::now() < deadline && reports.size() < count) {
            session.poll();
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
        return reports.size() >= count;
    }
};

SimExchangeConfig fastConfig() {
    SimExchangeConfig config;
    config.seed = 42;
    config.jitterTicks = 0;
    config.latencyP50Ms = 1;
    config.latencyP99Ms = 3;
    return config;
}

void tc01_loginSubscribe() {
    Harness h(fastConfig());
    check(h.session.state() == SessionState::READY, "session READY");
    h.feed(100.00, 10, 100.02, 10);
    check(!h.session.books().empty(), "tick received");
    std::cout << "[PASS] TC-T027-01 登录/订阅\n";
}

void tc02_limitFill() {
    Harness h(fastConfig());
    h.feed(100.00, 10, 100.02, 10);
    OrderRequest order;
    order.clientOrderId = 1;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.02;
    order.qty = 1;
    order.timeInForce = "DAY";
    auto ack = h.session.placeOrder(order);
    check(ack.status == "SENT", "ack SENT");
    check(h.waitFor(1, 50), "fill report");
    check(h.reports[0].status == "FILLED", "FILLED");
    check(h.reports[0].filledQty == 1, "filled 1");
    std::cout << "[PASS] TC-T027-02 限价成交\n";
}

void tc03_partial() {
    Harness h(fastConfig());
    h.feed(100.00, 10, 100.02, 2);
    OrderRequest order;
    order.clientOrderId = 2;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.02;
    order.qty = 5;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    check(h.waitFor(1, 50), "partial report");
    check(h.reports[0].status == "PARTIAL", "PARTIAL");
    check(h.reports[0].filledQty == 2, "filled 2");
    check(h.reports[0].remainingQty == 3, "remaining 3");

    h.feed(100.00, 10, 100.02, 3);
    check(h.waitFor(2, 50), "fill remaining");
    check(h.reports[1].status == "FILLED", "FILLED after refill");
    check(h.reports[1].filledQty == 5, "filled 5");
    std::cout << "[PASS] TC-T027-03 部分成交\n";
}

void tc04_fakFok() {
    Harness h(fastConfig());
    h.feed(100.00, 10, 100.02, 1);
    OrderRequest fak;
    fak.clientOrderId = 3;
    fak.instrumentId = "au2612";
    fak.side = Side::BUY;
    fak.price = 100.02;
    fak.qty = 2;
    fak.timeInForce = "FAK";
    h.session.placeOrder(fak);
    check(h.waitFor(1, 50), "FAK terminal report");
    check(h.reports[0].filledQty == 1, "FAK partial 1");
    check(h.reports[0].status == "CANCELED", "FAK remainder canceled");
    check(h.reports[0].remainingQty == 1, "FAK remaining 1");

    h.reports.clear();
    h.feed(100.00, 10, 100.02, 1);
    OrderRequest fok;
    fok.clientOrderId = 4;
    fok.instrumentId = "au2612";
    fok.side = Side::BUY;
    fok.price = 100.02;
    fok.qty = 2;
    fok.timeInForce = "FOK";
    h.session.placeOrder(fok);
    check(h.waitFor(1, 50), "FOK report");
    check(h.reports[0].status == "CANCELED", "FOK canceled");
    check(h.reports[0].filledQty == 0, "FOK no fill");
    std::cout << "[PASS] TC-T027-04 FAK/FOK\n";
}

void tc05_cancel() {
    Harness h(fastConfig());
    h.feed(100.00, 10, 100.02, 10);
    OrderRequest order;
    order.clientOrderId = 5;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 99.00;
    order.qty = 1;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    auto report = h.session.cancelOrder(5);
    check(report.status == "CANCELED", "cancel ack");
    check(h.waitFor(1, 50), "cancel report");
    check(h.reports[0].status == "CANCELED", "CANCELED");
    std::cout << "[PASS] TC-T027-05 撤单\n";
}

void tc06_latency() {
    SimExchangeConfig config = fastConfig();
    config.latencyP50Ms = 5;
    config.latencyP99Ms = 15;
    Harness h(config);
    h.feed(100.00, 10, 100.02, 10);
    OrderRequest order;
    order.clientOrderId = 6;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.02;
    order.qty = 1;
    order.timeInForce = "DAY";
    const auto start = std::chrono::steady_clock::now();
    h.session.placeOrder(order);
    check(h.waitFor(1, 100), "latency report");
    const auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - start).count();
    check(elapsed >= 1, "delay lower bound");
    check(elapsed <= 100, "delay upper bound");
    std::cout << "[PASS] TC-T027-06 异步延迟 (" << elapsed << "ms)\n";
}

void tc07_reject() {
    SimExchangeConfig config = fastConfig();
    config.rejectRate = 1.0;
    Harness h(config);
    h.feed(100.00, 10, 100.02, 10);
    OrderRequest order;
    order.clientOrderId = 7;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.02;
    order.qty = 1;
    order.timeInForce = "DAY";
    auto ack = h.session.placeOrder(order);
    check(ack.status == "REJECTED", "random reject");
    std::cout << "[PASS] TC-T027-07 拒单\n";
}

void tc08_reconnect() {
    Harness h(fastConfig());
    h.session.logout();
    check(h.session.state() == SessionState::DOWN, "logout state");
    check(h.session.login(), "relogin");
    check(h.session.state() == SessionState::READY, "ready after relogin");
    check(h.session.subscribe({"au2612"}), "resubscribe");
    std::cout << "[PASS] TC-T027-08 断线重连\n";
}

void tc09_query() {
    Harness h(fastConfig());
    h.feed(100.00, 10, 100.02, 10);
    OrderRequest order;
    order.clientOrderId = 9;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.02;
    order.qty = 2;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    check(h.waitFor(1, 50), "fill for query");
    auto account = h.session.queryAccount();
    auto positions = h.session.queryPositions();
    check(account.balance < 1'000'000.0, "balance decreased");
    check(positions.size() == 1, "one position");
    check(positions[0].longQty == 2, "long 2");
    std::cout << "[PASS] TC-T027-09 资金/持仓查询\n";
}

std::vector<OrderReport> runDeterministicScenario() {
    SimExchangeConfig config = fastConfig();
    config.seed = 7;
    config.jitterTicks = 1.0;
    config.latencyP50Ms = 1;
    config.latencyP99Ms = 4;
    Harness h(config);
    h.feed(100.00, 10, 100.02, 3);
    OrderRequest order;
    order.clientOrderId = 10;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.10;
    order.qty = 3;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    h.waitFor(1, 100);
    return h.reports;
}

void tc10_deterministic() {
    auto a = runDeterministicScenario();
    auto b = runDeterministicScenario();
    check(a.size() == b.size(), "same report count");
    for (size_t i = 0; i < std::min(a.size(), b.size()); i++) {
        check(a[i].status == b[i].status, "same status");
        check(a[i].filledQty == b[i].filledQty, "same filled qty");
        check(std::abs(a[i].avgPrice - b[i].avgPrice) < 1e-9, "same avg price");
    }
    std::cout << "[PASS] TC-T027-10 固定 seed 可复现\n";
}

}  // namespace

int main() {
    tc01_loginSubscribe();
    tc02_limitFill();
    tc03_partial();
    tc04_fakFok();
    tc05_cancel();
    tc06_latency();
    tc07_reject();
    tc08_reconnect();
    tc09_query();
    tc10_deterministic();
    if (failures != 0) {
        std::cerr << "ACCEPTANCE FAILED: " << failures << " check(s)\n";
        return 1;
    }
    std::cout << "ACCEPTANCE PASSED: 10/10\n";
    return 0;
}
