#pragma once

#include "ctp_log.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <filesystem>
#include <fstream>
#include <functional>
#include <iostream>
#include <limits>
#include <map>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

namespace qf {

using SteadyClock = std::chrono::steady_clock;
using TimePoint = SteadyClock::time_point;

/** Event queue with strict high/low priority. High events are never dropped. */
class EventQueue {
public:
    using Event = std::function<void()>;

    explicit EventQueue(std::size_t maxLow = 4096, std::size_t maxHigh = 65536)
        : maxLow_(maxLow), maxHigh_(maxHigh) {}

    bool pushHigh(Event event) {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (high_.size() >= maxHigh_) {
                highRejected_.fetch_add(1, std::memory_order_relaxed);
                return false;
            }
            high_.push_back(std::move(event));
        }
        cv_.notify_one();
        return true;
    }

    bool pushLow(Event event) {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (low_.size() >= maxLow_) {
                low_.pop_front();
                lowDropped_.fetch_add(1, std::memory_order_relaxed);
            }
            low_.push_back(std::move(event));
        }
        cv_.notify_one();
        return true;
    }

    bool popHigh(Event& out) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (high_.empty()) return false;
        out = std::move(high_.front());
        high_.pop_front();
        return true;
    }

    bool popLow(Event& out) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (low_.empty()) return false;
        out = std::move(low_.front());
        low_.pop_front();
        return true;
    }

    /** Wait until an event arrives or deadline. Returns true when an event is available. */
    bool waitUntil(TimePoint deadline) {
        std::unique_lock<std::mutex> lock(mutex_);
        auto ready = [this] { return !high_.empty() || !low_.empty(); };
        if (ready()) return true;
        if (deadline == TimePoint::max()) {
            cv_.wait(lock, ready);
            return true;
        }
        return cv_.wait_until(lock, deadline, ready);
    }

    void wake() { cv_.notify_all(); }

    std::size_t highSize() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return high_.size();
    }
    std::size_t lowSize() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return low_.size();
    }
    std::uint64_t lowDropped() const { return lowDropped_.load(std::memory_order_relaxed); }
    std::uint64_t highRejected() const {
        return highRejected_.load(std::memory_order_relaxed);
    }

private:
    mutable std::mutex mutex_;
    std::condition_variable cv_;
    std::deque<Event> high_;
    std::deque<Event> low_;
    std::size_t maxLow_;
    std::size_t maxHigh_;
    std::atomic<std::uint64_t> lowDropped_{0};
    std::atomic<std::uint64_t> highRejected_{0};
};

/** Monotonic-clock deadline scheduler; repeating tasks fire from trigger time. */
class DeadlineScheduler {
public:
    using Callback = std::function<void()>;

    void scheduleEvery(const std::string& id, std::chrono::milliseconds interval,
                       Callback callback) {
        if (interval.count() <= 0) interval = std::chrono::milliseconds(1);
        Task task;
        task.next = SteadyClock::now() + interval;
        task.interval = interval;
        task.repeating = true;
        task.callback = std::move(callback);
        tasks_[id] = std::move(task);
    }

    void scheduleAfter(const std::string& id, std::chrono::milliseconds delay,
                       Callback callback) {
        if (delay.count() < 0) delay = std::chrono::milliseconds(0);
        Task task;
        task.next = SteadyClock::now() + delay;
        task.interval = std::chrono::milliseconds(0);
        task.repeating = false;
        task.callback = std::move(callback);
        tasks_[id] = std::move(task);
    }

    void cancel(const std::string& id) { tasks_.erase(id); }

    TimePoint nextDeadline() const {
        TimePoint earliest = TimePoint::max();
        for (const auto& item : tasks_) {
            if (item.second.next < earliest) earliest = item.second.next;
        }
        return earliest;
    }

    std::size_t runDue(TimePoint now) {
        std::size_t ran = 0;
        while (ran < 100000) {
            auto best = tasks_.end();
            for (auto it = tasks_.begin(); it != tasks_.end(); ++it) {
                if (it->second.next <= now
                    && (best == tasks_.end() || it->second.next < best->second.next)) {
                    best = it;
                }
            }
            if (best == tasks_.end()) break;
            Callback callback = best->second.callback;
            if (best->second.repeating) {
                best->second.next = now + best->second.interval;
            } else {
                tasks_.erase(best);
            }
            if (callback) {
                try {
                    callback();
                } catch (const std::exception& ex) {
                    qf::log::error("ctp.system.deadline_task_failed",
                        {{"message", "deadline task failed"}, {"error", ex.what()}});
                } catch (...) {
                    qf::log::error("ctp.system.deadline_task_failed",
                        {{"message", "deadline task failed"}, {"error", "unknown error"}});
                }
            }
            ++ran;
        }
        return ran;
    }

private:
    struct Task {
        TimePoint next{};
        std::chrono::milliseconds interval{0};
        bool repeating{false};
        Callback callback;
    };
    std::map<std::string, Task> tasks_;
};

/** Single background worker used for file writes, sequence flush and fee refresh. */
class AsyncWorker {
public:
    AsyncWorker() : thread_([this] { run(); }) {}
    ~AsyncWorker() { close(); }
    AsyncWorker(const AsyncWorker&) = delete;
    AsyncWorker& operator=(const AsyncWorker&) = delete;

    bool submit(std::function<void()> task) {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (stopping_) return false;
            tasks_.push_back(std::move(task));
        }
        cv_.notify_one();
        return true;
    }

    void close() {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (stopping_) return;
            stopping_ = true;
        }
        cv_.notify_all();
        if (thread_.joinable()) thread_.join();
    }

    std::size_t pending() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return tasks_.size();
    }

private:
    void run() {
        for (;;) {
            std::function<void()> task;
            {
                std::unique_lock<std::mutex> lock(mutex_);
                cv_.wait(lock, [this] { return stopping_ || !tasks_.empty(); });
                if (tasks_.empty()) {
                    if (stopping_) return;
                    continue;
                }
                task = std::move(tasks_.front());
                tasks_.pop_front();
            }
            try {
                if (task) task();
            } catch (const std::exception& ex) {
                qf::log::error("ctp.system.async_worker_failed",
                    {{"message", "async worker task failed"}, {"error", ex.what()}});
            } catch (...) {
                qf::log::error("ctp.system.async_worker_failed",
                    {{"message", "async worker task failed"}, {"error", "unknown error"}});
            }
        }
    }

    mutable std::mutex mutex_;
    std::condition_variable cv_;
    std::deque<std::function<void()>> tasks_;
    bool stopping_{false};
    std::thread thread_;
};

using AsyncFileWriter = AsyncWorker;

/** Atomic replace of a file by writing .tmp then rename. Never throws. */
inline bool atomicWriteFile(const std::string& path, const std::string& content,
                            std::string* error = nullptr) {
    try {
        const std::filesystem::path target(path);
        if (target.has_parent_path()) {
            std::filesystem::create_directories(target.parent_path());
        }
        std::filesystem::path tmp = target;
        tmp += ".tmp";
        {
            std::ofstream out(tmp, std::ios::binary | std::ios::trunc);
            if (!out) {
                if (error) *error = "cannot open " + tmp.string();
                return false;
            }
            out.write(content.data(), static_cast<std::streamsize>(content.size()));
            out.flush();
            if (!out.good()) {
                if (error) *error = "write failed " + tmp.string();
                return false;
            }
        }
        std::error_code ec;
        std::filesystem::rename(tmp, target, ec);
        if (ec) {
            if (error) *error = "rename failed " + target.string() + ": " + ec.message();
            std::error_code ignored;
            std::filesystem::remove(tmp, ignored);
            return false;
        }
        return true;
    } catch (const std::exception& ex) {
        if (error) *error = ex.what();
        return false;
    } catch (...) {
        if (error) *error = "unknown write error";
        return false;
    }
}

enum class MetricId : std::size_t {
    OrderQueueToCtp = 0,
    ReportToAeron,
    TradeToAeron,
    TickToAeron,
    QueryRoundTrip,
    EventLoopWait,
    EventProcess,
    AerPoll,
    Count
};

inline const char* metricName(MetricId id) {
    switch (id) {
        case MetricId::OrderQueueToCtp: return "order_queue_to_ctp";
        case MetricId::ReportToAeron: return "report_to_aeron";
        case MetricId::TradeToAeron: return "trade_to_aeron";
        case MetricId::TickToAeron: return "tick_to_aeron";
        case MetricId::QueryRoundTrip: return "query_roundtrip";
        case MetricId::EventLoopWait: return "event_loop_wait";
        case MetricId::EventProcess: return "event_process";
        case MetricId::AerPoll: return "aeron_poll";
        default: return "unknown";
    }
}

enum class CounterId : std::size_t {
    LowDropped = 0,
    HighRejected,
    QueryTimeouts,
    QueryErrors,
    IncompleteQueries,
    LateReports,
    DuplicateReports,
    UnknownOrders,
    Count
};

inline const char* counterName(CounterId id) {
    switch (id) {
        case CounterId::LowDropped: return "low_dropped";
        case CounterId::HighRejected: return "high_rejected";
        case CounterId::QueryTimeouts: return "query_timeouts";
        case CounterId::QueryErrors: return "query_errors";
        case CounterId::IncompleteQueries: return "incomplete_queries";
        case CounterId::LateReports: return "late_reports";
        case CounterId::DuplicateReports: return "duplicate_reports";
        case CounterId::UnknownOrders: return "unknown_orders";
        default: return "unknown";
    }
}

class LatencyMetrics {
public:
    LatencyMetrics() {
        for (auto& counter : counters_) counter.store(0, std::memory_order_relaxed);
    }

    void observe(MetricId id, std::chrono::nanoseconds duration) {
        const std::uint64_t ns = duration.count() <= 0
            ? 0 : static_cast<std::uint64_t>(duration.count());
        observeNs(id, ns);
    }

    void observeSince(MetricId id, TimePoint start) {
        const auto now = SteadyClock::now();
        if (now >= start) {
            observe(id, std::chrono::duration_cast<std::chrono::nanoseconds>(now - start));
        }
    }

    void observeNs(MetricId id, std::uint64_t ns) {
        Bucket& bucket = buckets_[static_cast<std::size_t>(id)];
        bucket.count.fetch_add(1, std::memory_order_relaxed);
        bucket.totalNs.fetch_add(ns, std::memory_order_relaxed);
        std::uint64_t previous = bucket.maxNs.load(std::memory_order_relaxed);
        while (ns > previous
               && !bucket.maxNs.compare_exchange_weak(
                   previous, ns, std::memory_order_relaxed, std::memory_order_relaxed)) {
        }
        const std::size_t index = ns == 0
            ? 0 : std::min<std::size_t>(63, 63u - static_cast<unsigned>(__builtin_clzll(ns)));
        bucket.histogram[index].fetch_add(1, std::memory_order_relaxed);
    }

    void increment(CounterId id, std::uint64_t delta = 1) {
        counters_[static_cast<std::size_t>(id)].fetch_add(delta, std::memory_order_relaxed);
    }

    std::uint64_t count(MetricId id) const {
        return buckets_[static_cast<std::size_t>(id)].count.load(std::memory_order_relaxed);
    }

    std::uint64_t counter(CounterId id) const {
        return counters_[static_cast<std::size_t>(id)].load(std::memory_order_relaxed);
    }

    std::string summary() const {
        std::ostringstream out;
        for (std::size_t i = 0; i < static_cast<std::size_t>(MetricId::Count); ++i) {
            const auto& bucket = buckets_[i];
            const auto n = bucket.count.load(std::memory_order_relaxed);
            const auto total = bucket.totalNs.load(std::memory_order_relaxed);
            const auto maxNs = bucket.maxNs.load(std::memory_order_relaxed);
            const auto avg = n == 0 ? 0 : total / n;
            out << metricName(static_cast<MetricId>(i)) << "={count=" << n
                << ",avg_us=" << (avg / 1000.0) << ",max_us=" << (maxNs / 1000.0)
                << ",p99_upper_us=" << (bucket.percentileUpperNs(0.99) / 1000.0) << "}";
            if (i + 1 < static_cast<std::size_t>(MetricId::Count)) out << " ";
        }
        for (std::size_t i = 0; i < static_cast<std::size_t>(CounterId::Count); ++i) {
            const auto value = counters_[i].load(std::memory_order_relaxed);
            if (value > 0) {
                out << " " << counterName(static_cast<CounterId>(i)) << "=" << value;
            }
        }
        return out.str();
    }

private:
    struct Bucket {
        std::atomic<std::uint64_t> count{0};
        std::atomic<std::uint64_t> totalNs{0};
        std::atomic<std::uint64_t> maxNs{0};
        std::array<std::atomic<std::uint64_t>, 64> histogram{};

        std::uint64_t percentileUpperNs(double percentile) const {
            std::uint64_t total = 0;
            for (const auto& bucket : histogram) {
                total += bucket.load(std::memory_order_relaxed);
            }
            if (total == 0) return 0;
            const double target = percentile * static_cast<double>(total);
            std::uint64_t cumulative = 0;
            for (std::size_t i = 0; i < histogram.size(); ++i) {
                cumulative += histogram[i].load(std::memory_order_relaxed);
                if (static_cast<double>(cumulative) >= target) {
                    // Upper bound of power-of-two bucket i.
                    return i >= 63 ? std::numeric_limits<std::uint64_t>::max()
                                   : (std::uint64_t{1} << (i + 1));
                }
            }
            return maxNs.load(std::memory_order_relaxed);
        }
    };

    std::array<Bucket, static_cast<std::size_t>(MetricId::Count)> buckets_;
    std::array<std::atomic<std::uint64_t>,
               static_cast<std::size_t>(CounterId::Count)> counters_{};
};

/** Tracks pushed MD ticks separately from fallback query responses. */
class MarketDataSilenceTracker {
public:
    void onSessionStart(TimePoint now) { lastPushNs_.store(toNs(now)); }
    void onPush(TimePoint now) { lastPushNs_.store(toNs(now)); }
    void onQueryResponse(TimePoint now) { lastQueryResponseNs_.store(toNs(now)); }
    void onRebuild(TimePoint now) { lastRebuildNs_.store(toNs(now)); }

    bool shouldRebuild(TimePoint now,
                       std::chrono::milliseconds pushSilence = std::chrono::seconds(5),
                       std::chrono::milliseconds cooldown = std::chrono::seconds(10),
                       bool trading = true) const {
        if (!trading) return false;
        const std::int64_t push = lastPushNs_.load();
        if (push < 0) return false;
        const std::int64_t nowNs = toNs(now);
        if (nowNs - push <= std::chrono::duration_cast<std::chrono::nanoseconds>(
                pushSilence).count()) {
            return false;
        }
        const std::int64_t rebuild = lastRebuildNs_.load();
        return rebuild < 0
            || nowNs - rebuild > std::chrono::duration_cast<std::chrono::nanoseconds>(
                cooldown).count();
    }

    std::int64_t lastPushNs() const { return lastPushNs_.load(); }
    std::int64_t lastQueryResponseNs() const { return lastQueryResponseNs_.load(); }
    std::int64_t lastRebuildNs() const { return lastRebuildNs_.load(); }

private:
    static std::int64_t toNs(TimePoint time) {
        return static_cast<std::int64_t>(
            std::chrono::duration_cast<std::chrono::nanoseconds>(
                time.time_since_epoch()).count());
    }

    std::atomic<std::int64_t> lastPushNs_{-1};
    std::atomic<std::int64_t> lastQueryResponseNs_{-1};
    std::atomic<std::int64_t> lastRebuildNs_{-1};
};

enum class QueryKind : std::size_t {
    Account = 0,
    Positions,
    Orders,
    Trades,
    Count
};

inline const char* queryKindName(QueryKind kind) {
    switch (kind) {
        case QueryKind::Account: return "account";
        case QueryKind::Positions: return "positions";
        case QueryKind::Orders: return "orders";
        case QueryKind::Trades: return "trades";
        default: return "unknown";
    }
}

/** Single-in-flight per query kind, global CTP query cadence, explicit timeout. */
class AsyncQueryScheduler {
    struct Entry {
        bool active{false};
        std::uint64_t token{0};
        std::uint64_t sessionRequestId{0};
        TimePoint deadline{};
    };

public:
    explicit AsyncQueryScheduler(
        std::chrono::milliseconds minInterval = std::chrono::milliseconds(1100),
        std::chrono::milliseconds timeout = std::chrono::seconds(5))
        : minInterval_(minInterval), timeout_(timeout) {}

    bool canStart(QueryKind kind, TimePoint now) const {
        const Entry& item = slot(kind);
        if (item.active) return false;
        return !hasLastStart_ || now - lastStart_ >= minInterval_;
    }

    bool tryStart(QueryKind kind, std::uint64_t token, std::uint64_t sessionRequestId,
                  TimePoint now) {
        Entry& item = slot(kind);
        if (item.active) return false;
        if (hasLastStart_
            && now - lastStart_ < minInterval_) {
            return false;
        }
        item.active = true;
        item.token = token;
        item.sessionRequestId = sessionRequestId;
        item.deadline = now + timeout_;
        hasLastStart_ = true;
        lastStart_ = now;
        return true;
    }

    bool finish(QueryKind kind, std::uint64_t token) {
        Entry& item = slot(kind);
        if (!item.active || item.token != token) return false;
        item.active = false;
        return true;
    }

    struct Expired {
        QueryKind kind{};
        std::uint64_t token{0};
        std::uint64_t sessionRequestId{0};
    };

    std::vector<Expired> expire(TimePoint now) {
        std::vector<Expired> expired;
        for (std::size_t i = 0; i < static_cast<std::size_t>(QueryKind::Count); ++i) {
            Entry& item = entries_[i];
            if (item.active && now >= item.deadline) {
                expired.push_back(Expired{static_cast<QueryKind>(i), item.token,
                                          item.sessionRequestId});
                item.active = false;
            }
        }
        return expired;
    }

    bool isActive(QueryKind kind) const { return slot(kind).active; }
    std::uint64_t token(QueryKind kind) const { return slot(kind).token; }
    TimePoint nextDeadline() const {
        TimePoint earliest = TimePoint::max();
        for (const auto& item : entries_) {
            if (item.active && item.deadline < earliest) earliest = item.deadline;
        }
        return earliest;
    }
    TimePoint lastStart() const { return hasLastStart_ ? lastStart_ : TimePoint::max(); }
    std::chrono::milliseconds minInterval() const { return minInterval_; }
    std::chrono::milliseconds timeout() const { return timeout_; }

private:
    Entry& slot(QueryKind kind) {
        return entries_[static_cast<std::size_t>(kind)];
    }
    const Entry& slot(QueryKind kind) const {
        return entries_[static_cast<std::size_t>(kind)];
    }

    std::array<Entry, static_cast<std::size_t>(QueryKind::Count)> entries_;
    bool hasLastStart_{false};
    TimePoint lastStart_{};
    std::chrono::milliseconds minInterval_;
    std::chrono::milliseconds timeout_;
};

/** Drain a poll callback while it makes progress, bounded by a wall-clock budget. */
template <typename Poll>
int drainWithBudget(Poll&& poll, std::chrono::microseconds budget) {
    const auto start = SteadyClock::now();
    int total = 0;
    for (;;) {
        const int processed = poll();
        total += processed;
        if (processed <= 0) break;
        if (SteadyClock::now() - start >= budget) break;
    }
    return total;
}

}  // namespace qf
