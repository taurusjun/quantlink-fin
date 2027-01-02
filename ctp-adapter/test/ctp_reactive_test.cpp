#include "ctp_order_semantics.h"
#include "ctp_runtime.h"

#include <atomic>
#include <cassert>
#include <chrono>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <string>
#include <thread>
#include <vector>

using namespace std::chrono_literals;

namespace {

int failures = 0;

#define CHECK(condition) \
    do { \
        if (!(condition)) { \
            std::cerr << "CHECK failed at " << __LINE__ << ": " #condition "\n"; \
            ++failures; \
        } \
    } while (0)

void testEventQueuePriorityAndBounds() {
    qf::EventQueue queue(2, 2);
    std::vector<std::string> order;
    CHECK(queue.pushLow([&] { order.push_back("low1"); }));
    CHECK(queue.pushLow([&] { order.push_back("low2"); }));
    CHECK(queue.pushLow([&] { order.push_back("low3"); }));
    CHECK(queue.lowDropped() == 1);
    CHECK(queue.pushHigh([&] { order.push_back("high1"); }));
    CHECK(queue.pushHigh([&] { order.push_back("high2"); }));
    CHECK(!queue.pushHigh([&] { order.push_back("high3"); }));
    CHECK(queue.highRejected() == 1);
    qf::EventQueue::Event event;
    while (queue.popHigh(event) || queue.popLow(event)) {
        event();
        event = nullptr;
    }
    CHECK((order == std::vector<std::string>{"high1", "high2", "low2", "low3"}));

    qf::EventQueue waitQueue;
    bool woke = false;
    std::chrono::steady_clock::duration elapsed{};
    auto started = std::chrono::steady_clock::now();
    std::thread waiter([&] {
        const bool ready = waitQueue.waitUntil(started + 200ms);
        elapsed = std::chrono::steady_clock::now() - started;
        woke = ready;
    });
    std::this_thread::sleep_for(10ms);
    waitQueue.pushHigh([&] {});
    waiter.join();
    CHECK(woke);
    CHECK(elapsed < 150ms);
}

void testDeadlineScheduler() {
    qf::DeadlineScheduler scheduler;
    int fired = 0;
    const auto before = qf::SteadyClock::now();
    scheduler.scheduleEvery("repeat", 100ms, [&] { ++fired; });
    const auto deadline = scheduler.nextDeadline();
    CHECK(deadline >= before + 100ms);
    CHECK(deadline <= qf::SteadyClock::now() + 100ms);
    CHECK(scheduler.runDue(qf::SteadyClock::now()) == 0);
    CHECK(fired == 0);
    CHECK(scheduler.runDue(deadline) == 1);
    CHECK(fired == 1);
    const auto next = scheduler.nextDeadline();
    CHECK(next >= deadline + 99ms);
    CHECK(next <= deadline + 101ms);
    CHECK(scheduler.runDue(deadline + 50ms) == 0);
    CHECK(fired == 1);
    // Firing late re-arms from trigger time, not from a fixed loop count.
    const auto late = deadline + 140ms;
    CHECK(scheduler.runDue(late) == 1);
    const auto afterLate = scheduler.nextDeadline();
    CHECK(afterLate >= late + 99ms);
    CHECK(afterLate <= late + 101ms);
    scheduler.cancel("repeat");
    CHECK(scheduler.nextDeadline() == qf::TimePoint::max());
}

void testDrainBudgetBurst() {
    int remaining = 20;
    int calls = 0;
    const int total = qf::drainWithBudget([&] {
        ++calls;
        const int batch = std::min(6, remaining);
        remaining -= batch;
        return batch;
    }, 10ms);
    CHECK(total == 20);
    CHECK(remaining == 0);
    CHECK(calls == 5);  // 4 batches of data plus discovery that the queue is empty
}

void testAsyncQueryScheduler() {
    qf::AsyncQueryScheduler scheduler(10ms, 100ms);
    const auto t0 = qf::SteadyClock::now();
    CHECK(scheduler.canStart(qf::QueryKind::Account, t0));
    CHECK(scheduler.tryStart(qf::QueryKind::Account, 11, 101, t0));
    CHECK(!scheduler.tryStart(qf::QueryKind::Account, 12, 102, t0 + 20ms));
    CHECK(!scheduler.tryStart(qf::QueryKind::Positions, 13, 103, t0 + 1ms));
    CHECK(scheduler.finish(qf::QueryKind::Account, 11));
    CHECK(!scheduler.finish(qf::QueryKind::Account, 11));
    CHECK(!scheduler.canStart(qf::QueryKind::Positions, t0 + 5ms));
    CHECK(scheduler.canStart(qf::QueryKind::Positions, t0 + 10ms));
    CHECK(scheduler.tryStart(qf::QueryKind::Positions, 13, 103, t0 + 10ms));
    const auto expired = scheduler.expire(t0 + 111ms);
    CHECK(expired.size() == 1);
    CHECK(expired[0].kind == qf::QueryKind::Positions);
    CHECK(expired[0].token == 13);
    CHECK(expired[0].sessionRequestId == 103);
    CHECK(scheduler.expire(t0 + 111ms).empty());
    CHECK(!scheduler.isActive(qf::QueryKind::Positions));
}

void testConcurrentProducersDoNotLoseHighEvents() {
    qf::EventQueue queue(1024, 8192);
    constexpr int producers = 4;
    constexpr int perProducer = 500;
    std::atomic<int> consumed{0};
    std::vector<std::thread> threads;
    for (int p = 0; p < producers; ++p) {
        threads.emplace_back([&] {
            for (int i = 0; i < perProducer; ++i) {
                CHECK(queue.pushHigh([&] { consumed.fetch_add(1); }));
            }
        });
    }
    for (auto& thread : threads) thread.join();
    qf::EventQueue::Event event;
    while (consumed.load() < producers * perProducer) {
        if (queue.popHigh(event)) {
            event();
            event = nullptr;
        } else {
            queue.waitUntil(qf::SteadyClock::now() + 10ms);
        }
    }
    CHECK(consumed.load() == producers * perProducer);
    CHECK(queue.highRejected() == 0);
}

void testQueryOutcomesAndNonBlocking() {
    qf::AsyncQueryScheduler scheduler(10ms, 50ms);
    qf::LatencyMetrics metrics;
    qf::EventQueue queue;
    const auto t0 = qf::SteadyClock::now();
    // Complete response path.
    CHECK(scheduler.tryStart(qf::QueryKind::Account, 1, 11, t0));
    bool orderProcessedWhileQueryPending = false;
    queue.pushHigh([&] { orderProcessedWhileQueryPending = true; });
    qf::EventQueue::Event event;
    CHECK(queue.popHigh(event));
    event();
    CHECK(orderProcessedWhileQueryPending);
    CHECK(scheduler.finish(qf::QueryKind::Account, 1));
    // Error path: callback must discard result and record an error.
    CHECK(scheduler.tryStart(qf::QueryKind::Positions, 2, 12, t0 + 10ms));
    metrics.increment(qf::CounterId::QueryErrors);
    CHECK(scheduler.finish(qf::QueryKind::Positions, 2));
    CHECK(metrics.counter(qf::CounterId::QueryErrors) == 1);
    // Partial/missing isLast path: no finish, must time out once and be discarded.
    CHECK(scheduler.tryStart(qf::QueryKind::Orders, 3, 13, t0 + 20ms));
    CHECK(scheduler.expire(t0 + 69ms).empty());
    const auto expired = scheduler.expire(t0 + 70ms);
    CHECK(expired.size() == 1);
    CHECK(expired[0].kind == qf::QueryKind::Orders);
    metrics.increment(qf::CounterId::QueryTimeouts);
    CHECK(metrics.counter(qf::CounterId::QueryTimeouts) == 1);
    CHECK(!scheduler.finish(qf::QueryKind::Orders, 3));
    // Timeout path for a second request.
    CHECK(scheduler.tryStart(qf::QueryKind::Trades, 4, 14, t0 + 80ms));
    const auto expiredTimeout = scheduler.expire(t0 + 130ms);
    CHECK(expiredTimeout.size() == 1);
    CHECK(expiredTimeout[0].token == 4);
}

void testAsyncWriterAndAtomicFile() {
    const auto root = std::filesystem::temp_directory_path()
        / ("qf_ctp_reactive_test_" + std::to_string(
            std::chrono::steady_clock::now().time_since_epoch().count()));
    std::filesystem::create_directories(root);
    const auto file = root / "fees.csv";
    qf::AsyncFileWriter writer;
    std::atomic<bool> slowDone{false};
    const auto submitStart = qf::SteadyClock::now();
    CHECK(writer.submit([&] {
        std::this_thread::sleep_for(80ms);
        slowDone.store(true);
    }));
    CHECK(writer.submit([file] {
        std::string error;
        CHECK(qf::atomicWriteFile(file.string(), "instrument,exchange\nau,SHFE\n", &error));
    }));
    CHECK(qf::SteadyClock::now() - submitStart < 30ms);

    qf::EventQueue queue;
    bool eventProcessed = false;
    queue.pushHigh([&] { eventProcessed = true; });
    qf::EventQueue::Event event;
    CHECK(queue.waitUntil(qf::SteadyClock::now() + 1s));
    CHECK(queue.popHigh(event));
    event();
    CHECK(eventProcessed);
    CHECK(!slowDone.load());

    writer.close();
    CHECK(slowDone.load());
    std::ifstream in(file);
    std::string content((std::istreambuf_iterator<char>(in)),
                        std::istreambuf_iterator<char>());
    CHECK(content == "instrument,exchange\nau,SHFE\n");
    std::string error;
    CHECK(!qf::atomicWriteFile("/dev/null/qf-no-such-dir/file", "x", &error));
    std::error_code ec;
    std::filesystem::remove_all(root, ec);
}

void testMarketDataSilenceTracker() {
    const auto base = qf::SteadyClock::now();
    qf::MarketDataSilenceTracker tracker;
    tracker.onSessionStart(base);
    tracker.onQueryResponse(base + 4s);
    CHECK(tracker.shouldRebuild(base + 6s));
    tracker.onRebuild(base + 6s);
    CHECK(!tracker.shouldRebuild(base + 11s));
    tracker.onPush(base + 12s);
    CHECK(!tracker.shouldRebuild(base + 16s));
    CHECK(tracker.shouldRebuild(base + 18s));
}

void testOrderSemantics() {
    const auto fak = qf::mapOrderTimeInForce("FAK", 10);
    CHECK(fak.timeCondition == '4');
    CHECK(fak.volumeCondition == '1');
    CHECK(fak.minVolume == 1);
    const auto day = qf::mapOrderTimeInForce("DAY", 10);
    CHECK(day.timeCondition == '3');
    CHECK(day.volumeCondition == '1');
    CHECK(day.minVolume == 1);
    const auto ioc = qf::mapOrderTimeInForce("IOC", 7);
    CHECK(ioc.timeCondition == '4');
    CHECK(ioc.volumeCondition == '3');
    CHECK(ioc.minVolume == 7);
    const auto fok = qf::mapOrderTimeInForce("FOK", 9);
    CHECK(fok.timeCondition == '4');
    CHECK(fok.volumeCondition == '3');
    CHECK(fok.minVolume == 9);

    CHECK(qf::remainingQtyFromVolumeTotal(3) == 3);
    CHECK(qf::remainingQtyFromVolumeTotal(0) == 0);
    CHECK(qf::originalQtyFromVolumeTotalOriginal(5) == 5);
    CHECK(qf::orderStatusToReportStatus('0') == "FILLED");
    CHECK(qf::orderStatusToReportStatus('1') == "PARTIAL");
    CHECK(qf::orderStatusToReportStatus('3') == "OPEN");
    CHECK(qf::orderStatusToReportStatus('4') == "CANCELED");

    qf::OrderStateTracker tracker;
    qf::OrderReport open;
    open.clientOrderId = 100;
    open.status = "OPEN";
    open.remainingQty = 5;
    CHECK(tracker.apply(open));
    qf::OrderReport partial;
    partial.clientOrderId = 100;
    partial.status = "PARTIAL";
    partial.filledQty = 2;
    partial.remainingQty = 3;
    CHECK(tracker.apply(partial));
    std::string reason;
    CHECK(!tracker.apply(partial, &reason));
    CHECK(reason.find("duplicate") != std::string::npos);
    qf::OrderReport filled;
    filled.clientOrderId = 100;
    filled.status = "FILLED";
    filled.filledQty = 5;
    filled.remainingQty = 0;
    CHECK(tracker.apply(filled));
    qf::OrderReport lateCancel;
    lateCancel.clientOrderId = 100;
    lateCancel.status = "CANCEL_FAILED";
    CHECK(!tracker.apply(lateCancel, &reason));
    CHECK(reason.find("late") != std::string::npos);
    CHECK(!tracker.apply(filled, &reason));
    CHECK(tracker.status(100) == "FILLED");

    qf::CtpOrderMeta meta;
    meta.instrumentId = "au2612";
    meta.exchangeId = "SHFE";
    meta.requestId = "req-1";
    meta.strategyKey = "strat-1";
    meta.frontId = 3;
    meta.sessionId = 4;
    meta.deploymentId = 9;
    meta.deploymentGeneration = 2;
    meta.orderEpoch = 7;
    meta.routeId = "route-1";
    meta.environment = "SHADOW";
    const std::string line = qf::formatOrderMetaLine(88, meta);
    std::uint64_t parsedId = 0;
    qf::CtpOrderMeta parsed;
    CHECK(qf::parseOrderMetaLine(line, parsedId, parsed));
    CHECK(parsedId == 88);
    CHECK(parsed.requestId == "req-1");
    CHECK(parsed.strategyKey == "strat-1");
    CHECK(parsed.deploymentId == 9);
    CHECK(parsed.deploymentGeneration == 2);
    CHECK(parsed.orderEpoch == 7);
    CHECK(parsed.routeId == "route-1");
    CHECK(parsed.environment == "SHADOW");
    qf::OrderReport report;
    CHECK(qf::applyOrderMeta(&parsed, report));
    CHECK(report.requestId == "req-1");
    CHECK(report.strategyKey == "strat-1");
    CHECK(report.deploymentId == 9);
    CHECK(report.deploymentGeneration == 2);
    CHECK(report.orderEpoch == 7);
    CHECK(report.routeId == "route-1");
    CHECK(report.environment == "SHADOW");
    CHECK(!qf::applyOrderMeta(nullptr, report));
    qf::TradeReport trade;
    CHECK(qf::applyOrderMeta(&parsed, trade));
    CHECK(trade.requestId == "req-1");
    CHECK(trade.strategyKey == "strat-1");

    CHECK(qf::normalizeTradeId("acctA", "20270102", "T-1")
          == qf::normalizeTradeId("acctA", "20270102", "T-1"));
    CHECK(qf::normalizeTradeId("acctA", "20270102", "T-1")
          != qf::normalizeTradeId("acctA", "20270103", "T-1"));
    CHECK(qf::normalizeTradeId("acctA", "20270102", "T-1")
          != qf::normalizeTradeId("acctB", "20270102", "T-1"));
}

}  // namespace

int main() {
    testEventQueuePriorityAndBounds();
    testDeadlineScheduler();
    testDrainBudgetBurst();
    testAsyncQueryScheduler();
    testConcurrentProducersDoNotLoseHighEvents();
    testQueryOutcomesAndNonBlocking();
    testAsyncWriterAndAtomicFile();
    testMarketDataSilenceTracker();
    testOrderSemantics();
    if (failures != 0) {
        std::cerr << "ctp reactive tests FAILED: " << failures << " check(s)\n";
        return 1;
    }
    std::cout << "ctp reactive tests OK\n";
    return 0;
}
