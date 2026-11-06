#include "sim_exchange.h"
#include "u50_replay.h"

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

    explicit Harness(SimExchangeConfig config, std::vector<std::string> instruments = {"au2612"})
        : session(config) {
        session.setReportHandler([this](const OrderReport& report) {
            reports.push_back(report);
        });
        if (!session.login()) {
            check(false, "login");
        }
        if (!session.subscribe(instruments)) {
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

void tc11_fiveLevelSweep() {
    Harness h(fastConfig());
    Tick tick;
    tick.instrumentId = "au2612";
    tick.bidPrices[0] = 99.98; tick.bidQtys[0] = 10;
    tick.askPrices[0] = 100.00; tick.askQtys[0] = 10;
    tick.askPrices[1] = 100.02; tick.askQtys[1] = 20;
    tick.lastPrice = 100.00;
    h.session.feedTick(tick);
    OrderRequest order;
    order.clientOrderId = 11;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.02;
    order.qty = 25;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    check(h.waitFor(1, 50), "5-level fill report");
    check(h.reports[0].status == "FILLED", "5-level FILLED");
    check(h.reports[0].filledQty == 25, "5-level filled 25");
    check(std::abs(h.reports[0].avgPrice - 100.012) < 1e-6, "5-level avg price");
    std::cout << "[PASS] TC-T027-11 5 档盘口扫单\n";
}

void tc12_u50Replay() {
    U50CsvReplay::Stats stats;
    auto ticks = U50CsvReplay::load("tests/fixtures/u50_sample.csv", {"ad2605"}, 1, &stats);
    check(ticks.size() == 1, "u50 one future tick");
    check(stats.malformed == 0, "u50 no malformed");
    check(ticks[0].instrumentId == "ad2605", "u50 instrument");
    check(ticks[0].askPrices[0] > 0, "u50 ask1");
    check(ticks[0].bidPrices[0] > 0, "u50 bid1");

    Harness h(fastConfig(), {"ad2605"});
    h.session.feedTick(ticks[0]);
    OrderRequest order;
    order.clientOrderId = 12;
    order.instrumentId = "ad2605";
    order.side = Side::BUY;
    order.price = ticks[0].askPrices[0];
    order.qty = 1;
    order.timeInForce = "FAK";
    h.session.placeOrder(order);
    check(h.waitFor(1, 50), "u50 order report");
    check(h.reports[0].status == "FILLED", "u50 FILLED");
    std::cout << "[PASS] TC-T027-12 u50 CSV 回放\n";
}

void tc13_exchangeRules() {
    SimExchangeConfig config = fastConfig();
    config.rules["au2612"] = InstrumentRule{0.02, 5, 1000, 110.0, 90.0, 0.10, 0.0001};
    Harness h(config);
    h.feed(100.00, 100, 100.02, 100);

    OrderRequest badTick;
    badTick.clientOrderId = 13;
    badTick.instrumentId = "au2612";
    badTick.side = Side::BUY;
    badTick.price = 100.01;
    badTick.qty = 5;
    badTick.timeInForce = "DAY";
    check(h.session.placeOrder(badTick).status == "REJECTED", "reject bad tick");

    OrderRequest badLot;
    badLot.clientOrderId = 14;
    badLot.instrumentId = "au2612";
    badLot.side = Side::BUY;
    badLot.price = 100.02;
    badLot.qty = 2;
    badLot.timeInForce = "DAY";
    check(h.session.placeOrder(badLot).status == "REJECTED", "reject bad lot");

    OrderRequest badBand;
    badBand.clientOrderId = 15;
    badBand.instrumentId = "au2612";
    badBand.side = Side::BUY;
    badBand.price = 120.00;
    badBand.qty = 5;
    badBand.timeInForce = "DAY";
    check(h.session.placeOrder(badBand).status == "REJECTED", "reject upper band");
    std::cout << "[PASS] TC-T027-13 SHFE 规则拒单\n";
}

void tc14_multiplierFee() {
    Harness h(fastConfig());
    h.feed(99.98, 10, 100.00, 10);
    OrderRequest order;
    order.clientOrderId = 16;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.00;
    order.qty = 1;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    check(h.waitFor(1, 50), "fill for fee");
    auto account = h.session.queryAccount();
    check(std::abs(account.balance - 999'980.0) < 1e-6, "mark-to-market balance");
    check(std::abs(account.commission - 10.0) < 1e-6, "commission 10");
    std::cout << "[PASS] TC-T027-14 乘数/手续费\n";
}

void tc15_disconnect() {
    SimExchangeConfig config = fastConfig();
    config.disconnectAfterOrders = 1;
    Harness h(config);
    h.feed(99.98, 10, 100.00, 10);
    OrderRequest order;
    order.clientOrderId = 17;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.00;
    order.qty = 1;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    check(h.session.state() == SessionState::DOWN, "disconnect after N orders");
    check(h.session.login(), "relogin after forced disconnect");
    check(h.session.state() == SessionState::READY, "ready after relogin");
    std::cout << "[PASS] TC-T027-15 故障注入断线\n";
}

void tc16_optionFill() {
    Harness h(fastConfig(), {"au2612C920"});
    Tick tick;
    tick.instrumentId = "au2612C920";
    tick.bidPrices[0] = 15.80; tick.bidQtys[0] = 10;
    tick.askPrices[0] = 15.82; tick.askQtys[0] = 10;
    tick.lastPrice = 15.81;
    h.session.feedTick(tick);
    OrderRequest order;
    order.clientOrderId = 18;
    order.instrumentId = "au2612C920";
    order.side = Side::BUY;
    order.price = 15.82;
    order.qty = 2;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    check(h.waitFor(1, 50), "option fill report");
    check(h.reports[0].status == "FILLED", "option FILLED");
    check(h.reports[0].filledQty == 2, "option filled 2");
    check(h.session.queryPositions()[0].longQty == 2, "option position 2");
    std::cout << "[PASS] TC-T027-16 期权撮合\n";
}

void tc17_queueProbability() {
    SimExchangeConfig config = fastConfig();
    config.restingFillProbability = 0.0;
    Harness h(config);
    h.feed(99.98, 10, 100.02, 10);
    OrderRequest order;
    order.clientOrderId = 19;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 99.00;
    order.qty = 1;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    // Resting order; then market drops through the limit.
    h.feed(98.00, 10, 98.02, 10);
    h.session.poll();
    std::this_thread::sleep_for(std::chrono::milliseconds(30));
    h.session.poll();
    check(h.reports.empty(), "probability 0 does not fill resting order");
    std::cout << "[PASS] TC-T027-17 队列成交概率\n";
}

void tc18_conditionalOrder() {
    Harness h(fastConfig());
    h.feed(99.98, 10, 100.02, 10);
    OrderRequest order;
    order.clientOrderId = 20;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 101.60;
    order.qty = 1;
    order.timeInForce = "DAY";
    order.stopPrice = 101.00;
    order.contingentCondition = "LAST_GE";
    h.session.placeOrder(order);
    check(h.session.conditional().count(20) == 1, "conditional resting");
    check(h.reports.empty(), "conditional not triggered yet");

    h.feed(101.40, 10, 101.60, 10);
    check(h.waitFor(1, 50), "conditional triggered fill");
    check(h.reports[0].status == "FILLED", "conditional FILLED");
    check(h.session.conditional().empty(), "conditional removed");
    std::cout << "[PASS] TC-T027-18 条件单触发\n";
}

void tc19_margin() {
    Harness h(fastConfig());
    h.feed(99.98, 10, 100.00, 10);
    OrderRequest order;
    order.clientOrderId = 21;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.00;
    order.qty = 1;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    check(h.waitFor(1, 50), "margin fill");
    auto account = h.session.queryAccount();
    check(std::abs(account.margin - 9'999.0) < 1e-6, "margin 9,999");
    check(std::abs(account.available - 989'981.0) < 1e-6, "available 989,981");
    std::cout << "[PASS] TC-T027-19 保证金计算\n";
}

void tc20_settlement() {
    Harness h(fastConfig());
    h.feed(99.98, 10, 100.00, 10);
    OrderRequest order;
    order.clientOrderId = 22;
    order.instrumentId = "au2612";
    order.side = Side::BUY;
    order.price = 100.00;
    order.qty = 1;
    order.timeInForce = "DAY";
    h.session.placeOrder(order);
    check(h.waitFor(1, 50), "settlement fill");
    const double settled = h.session.settle();
    check(std::abs(settled - (-10.0)) < 1e-6, "settlement marks -10");
    auto account = h.session.queryAccount();
    check(std::abs(account.balance - 999'980.0) < 1e-6, "balance after settlement");
    check(std::abs(account.margin - 9'999.0) < 1e-6, "margin after settlement");
    std::cout << "[PASS] TC-T027-20 结算\n";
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
    tc11_fiveLevelSweep();
    tc12_u50Replay();
    tc13_exchangeRules();
    tc14_multiplierFee();
    tc15_disconnect();
    tc16_optionFill();
    tc17_queueProbability();
    tc18_conditionalOrder();
    tc19_margin();
    tc20_settlement();
    if (failures != 0) {
        std::cerr << "ACCEPTANCE FAILED: " << failures << " check(s)\n";
        return 1;
    }
    std::cout << "ACCEPTANCE PASSED: 20/20\n";
    return 0;
}
