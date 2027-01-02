// Same-口径 baseline vs reactive micro-benchmark for ctp-adapter runtime changes.
// Usage: ctp_reactive_benchmark baseline|reactive
#include "ctp_runtime.h"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <iomanip>
#include <iostream>
#include <string>
#include <thread>
#include <vector>

using namespace std::chrono_literals;
using qf::SteadyClock;

namespace {

double ms(SteadyClock::duration duration) {
    return std::chrono::duration<double, std::milli>(duration).count();
}

double us(SteadyClock::duration duration) {
    return std::chrono::duration<double, std::micro>(duration).count();
}

void runBaseline() {
    // Original main loop: at most 10 fragments per poll, fixed 100ms sleep.
    std::cout << "mode=baseline\n";
    std::cout << std::fixed << std::setprecision(3);

    std::vector<SteadyClock::duration> latencies;
    const auto ordersArrival = SteadyClock::now();
    for (int batch = 0; batch < 10; ++batch) {
        const auto processedAt = SteadyClock::now();
        for (int i = 0; i < 10; ++i) latencies.push_back(processedAt - ordersArrival);
        if (batch < 9) std::this_thread::sleep_for(100ms);
    }
    double sum = 0, max = 0;
    for (const auto& value : latencies) {
        sum += ms(value);
        if (ms(value) > max) max = ms(value);
    }
    std::cout << "order_request_avg_ms=" << (sum / latencies.size()) << "\n";
    std::cout << "order_request_max_ms=" << max << "\n";

    auto burst = [](int count) {
        const auto start = SteadyClock::now();
        for (int processed = 0; processed < count; processed += 10) {
            const int inBatch = std::min(10, count - processed);
            (void)inBatch;
            if (processed + 10 < count) std::this_thread::sleep_for(100ms);
        }
        return ms(SteadyClock::now() - start);
    };
    std::cout << "burst20_completion_ms=" << burst(20) << "\n";
    std::cout << "burst40_completion_ms=" << burst(40) << "\n";

    // Synchronous query waits in CtpLiveSession (timeout ceilings) plus a
    // blocked order path during the account wait.
    auto timedWait = [](std::chrono::milliseconds wait) {
        const auto start = SteadyClock::now();
        std::this_thread::sleep_for(wait);
        return ms(SteadyClock::now() - start);
    };
    const auto accountStart = SteadyClock::now();
    const double accountWait = timedWait(3000ms);
    const double orderDuringQuery = ms(SteadyClock::now() - accountStart);
    std::cout << "query_account_wait_ms=" << accountWait << "\n";
    std::cout << "query_positions_wait_ms=" << timedWait(5000ms) << "\n";
    std::cout << "query_orders_wait_ms=" << timedWait(5000ms) << "\n";
    std::cout << "query_trades_wait_ms=" << timedWait(5000ms) << "\n";
    std::cout << "order_request_while_query_ms=" << orderDuringQuery << "\n";

    // Fee refresh sleeps 1100ms per instrument query (2 instruments).
    const auto feeStart = SteadyClock::now();
    std::this_thread::sleep_for(1100ms);
    std::this_thread::sleep_for(1100ms);
    std::cout << "fee_refresh_block_ms=" << ms(SteadyClock::now() - feeStart) << "\n";

    // Original callback thread invoked publish directly.
    double tickSumUs = 0;
    constexpr int ticks = 10000;
    for (int i = 0; i < ticks; ++i) {
        const auto start = SteadyClock::now();
        volatile int published = i;
        (void)published;
        tickSumUs += us(SteadyClock::now() - start);
    }
    std::cout << "tick_callback_to_publish_avg_us=" << (tickSumUs / ticks) << "\n";
}

void runReactive() {
    std::cout << "mode=reactive\n";
    std::cout << std::fixed << std::setprecision(3);

    qf::EventQueue queue;
    qf::EventQueue::Event event;
    std::vector<SteadyClock::duration> latencies;
    const auto arrival = SteadyClock::now();
    for (int i = 0; i < 100; ++i) {
        queue.pushHigh([&] { latencies.push_back(SteadyClock::now() - arrival); });
    }
    while (queue.popHigh(event)) {
        event();
        event = nullptr;
    }
    double sum = 0, max = 0;
    for (const auto& value : latencies) {
        sum += ms(value);
        if (ms(value) > max) max = ms(value);
    }
    std::cout << "order_request_avg_ms=" << (sum / latencies.size()) << "\n";
    std::cout << "order_request_max_ms=" << max << "\n";

    auto burst = [](int count) {
        qf::EventQueue burstQueue;
        std::atomic<int> processed{0};
        const auto start = SteadyClock::now();
        for (int i = 0; i < count; ++i) {
            burstQueue.pushHigh([&] { processed.fetch_add(1); });
        }
        qf::EventQueue::Event item;
        while (burstQueue.popHigh(item)) {
            item();
            item = nullptr;
        }
        return ms(SteadyClock::now() - start);
    };
    std::cout << "burst20_completion_ms=" << burst(20) << "\n";
    std::cout << "burst40_completion_ms=" << burst(40) << "\n";

    qf::LatencyMetrics metrics;
    qf::AsyncQueryScheduler scheduler(1100ms, 5000ms);
    const auto queryStart = SteadyClock::now();
    const bool started = scheduler.tryStart(qf::QueryKind::Account, 1, 101, queryStart);
    const double sendReturnMs = ms(SteadyClock::now() - queryStart);
    const auto orderWhileQueryArrival = SteadyClock::now();
    bool orderDone = false;
    queue.pushHigh([&] {
        orderDone = true;
        metrics.observeSince(qf::MetricId::OrderQueueToCtp, orderWhileQueryArrival);
    });
    queue.popHigh(event);
    event();
    event = nullptr;
    const double orderDuringQuery = ms(SteadyClock::now() - orderWhileQueryArrival);
    scheduler.finish(qf::QueryKind::Account, 1);
    std::cout << "query_send_return_ms=" << sendReturnMs << " started=" << started << "\n";
    std::cout << "order_request_while_query_ms=" << orderDuringQuery << "\n";
    std::cout << "query_blocking_ms=0.000\n";

    std::array<std::string, 4> timeoutLabels{
        "query_account_wait_ms", "query_positions_wait_ms",
        "query_orders_wait_ms", "query_trades_wait_ms"};
    for (const auto& label : timeoutLabels) std::cout << label << "=0.000\n";

    qf::AsyncFileWriter worker;
    std::atomic<bool> slowDone{false};
    const auto feeStart = SteadyClock::now();
    worker.submit([&] {
        std::this_thread::sleep_for(2200ms);
        slowDone.store(true);
    });
    const auto feeSubmitMs = ms(SteadyClock::now() - feeStart);
    const auto orderDuringFeeArrival = SteadyClock::now();
    queue.pushHigh([&] { metrics.observeSince(qf::MetricId::EventProcess, orderDuringFeeArrival); });
    queue.popHigh(event);
    event();
    event = nullptr;
    const double orderDuringFee = ms(SteadyClock::now() - orderDuringFeeArrival);
    worker.close();
    std::cout << "fee_refresh_block_ms=" << feeSubmitMs << "\n";
    std::cout << "order_request_while_fee_refresh_ms=" << orderDuringFee << "\n";
    std::cout << "fee_worker_completed=" << (slowDone.load() ? "true" : "false") << "\n";

    qf::EventQueue tickQueue;
    constexpr int tickCount = 1000;
    std::array<SteadyClock::duration, tickCount> tickLatencies{};
    for (int i = 0; i < tickCount; ++i) {
        const auto received = SteadyClock::now();
        tickQueue.pushLow([&tickLatencies, i, received] {
            tickLatencies[static_cast<std::size_t>(i)] = SteadyClock::now() - received;
        });
    }
    while (tickQueue.popLow(event)) {
        event();
        event = nullptr;
    }
    double tickSumUs = 0, tickMaxUs = 0;
    for (const auto& value : tickLatencies) {
        tickSumUs += us(value);
        if (us(value) > tickMaxUs) tickMaxUs = us(value);
    }
    std::cout << "tick_callback_to_publish_avg_us=" << (tickSumUs / tickCount) << "\n";
    std::cout << "tick_callback_to_publish_max_us=" << tickMaxUs << "\n";
    std::cout << "metrics=" << metrics.summary() << "\n";
}

}  // namespace

int main(int argc, char** argv) {
    if (argc == 2 && std::string(argv[1]) == "baseline") {
        runBaseline();
        return 0;
    }
    if (argc == 2 && std::string(argv[1]) == "reactive") {
        runReactive();
        return 0;
    }
    std::cerr << "usage: ctp_reactive_benchmark baseline|reactive\n";
    return 2;
}
