#include "sim_exchange.h"

#include <cassert>
#include <chrono>
#include <iostream>
#include <thread>
#include <vector>

using namespace qf;

static std::vector<OrderReport> waitReports(SimulatedExchangeSession& session, int ms) {
    std::vector<OrderReport> reports;
    session.setReportHandler([&](const OrderReport& report) { reports.push_back(report); });
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(ms);
    while (std::chrono::steady_clock::now() < deadline && reports.empty()) {
        session.poll();
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    return reports;
}

int main() {
    SimExchangeConfig config;
    config.seed = 42;
    config.jitterTicks = 0;
    config.latencyP50Ms = 1;
    config.latencyP99Ms = 3;
    SimulatedExchangeSession session(config);
    assert(session.login());
    assert(session.subscribe({"au2612"}));

    Tick tick;
    tick.instrumentId = "au2612";
    tick.bidPrice = 100.00;
    tick.bidQty = 5;
    tick.askPrice = 100.02;
    tick.askQty = 3;
    tick.lastPrice = 100.01;
    tick.timestampNanos = 1;
    session.feedTick(tick);

    // Limit buy crosses ask, partial fill (3 of 5), rest remains DAY.
    OrderRequest buy;
    buy.clientOrderId = 1;
    buy.instrumentId = "au2612";
    buy.side = Side::BUY;
    buy.price = 100.02;
    buy.qty = 5;
    buy.timeInForce = "DAY";
    auto ack = session.placeOrder(buy);
    assert(ack.status == "SENT");
    auto reports = waitReports(session, 30);
    assert(!reports.empty());
    assert(reports[0].status == "PARTIAL");
    assert(reports[0].filledQty == 3);
    assert(reports[0].remainingQty == 2);

    // Feed a new ask to fill the remaining 2.
    tick.askQty = 2;
    tick.timestampNanos = 2;
    session.feedTick(tick);
    reports.clear();
    session.setReportHandler([&](const OrderReport& report) { reports.push_back(report); });
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(30);
    while (std::chrono::steady_clock::now() < deadline && reports.empty()) {
        session.poll();
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    assert(!reports.empty());
    assert(reports[0].status == "FILLED");
    assert(reports[0].filledQty == 5);
    assert(session.queryPositions()[0].longQty == 5);

    // FAK: only 1 available, order 2 -> partial + cancel remainder.
    tick.askQty = 1;
    tick.timestampNanos = 3;
    session.feedTick(tick);
    OrderRequest fak;
    fak.clientOrderId = 2;
    fak.instrumentId = "au2612";
    fak.side = Side::BUY;
    fak.price = 100.02;
    fak.qty = 2;
    fak.timeInForce = "FAK";
    session.placeOrder(fak);
    reports.clear();
    session.setReportHandler([&](const OrderReport& report) { reports.push_back(report); });
    const auto deadline2 = std::chrono::steady_clock::now() + std::chrono::milliseconds(30);
    while (std::chrono::steady_clock::now() < deadline2 && reports.size() < 2) {
        session.poll();
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    assert(!reports.empty());
    assert(reports.back().status == "CANCELED");
    assert(reports.back().remainingQty == 1);

    std::cout << "sim exchange test OK\n";
    return 0;
}
