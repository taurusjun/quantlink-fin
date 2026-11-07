#pragma once

#include "ctp_session.h"

#include <chrono>
#include <cmath>
#include <cstdint>
#include <deque>
#include <map>
#include <memory>
#include <random>
#include <string>
#include <unordered_map>
#include <vector>

namespace qf {

struct InstrumentRule {
    double tickSize{0.02};
    int lotSize{1};
    int multiplier{1000};
    double upperLimit{0.0};
    double lowerLimit{0.0};
    double marginRate{0.10};
    double feeRate{0.0001};
};

struct SimExchangeConfig {
    std::uint64_t seed{42};
    double jitterTicks{0.0};
    double tickSize{0.02};
    int latencyP50Ms{2};
    int latencyP99Ms{15};
    double rejectRate{0.0};
    double restingFillProbability{1.0};
    bool partialFill{true};
    double initialBalance{1'000'000.0};
    double feeRate{0.0001};
    int disconnectAfterOrders{0};
    std::map<std::string, InstrumentRule> rules;
};

/**
 * Local simulated exchange implementing the CTP Adapter's CtpSession.
 *
 * It is intentionally transport-neutral: feed ticks with feedTick(), submit
 * orders with placeOrder(), and call poll() to deliver asynchronous reports.
 * Matching is price-time priority on the best bid/ask supplied by the feed.
 */
class SimulatedExchangeSession final : public CtpSession {
public:
    explicit SimulatedExchangeSession(SimExchangeConfig config = {})
        : config_(std::move(config)), rng_(config_.seed), balance_(config_.initialBalance) {
        if (config_.rules.empty()) {
            config_.rules["au2612"] = InstrumentRule{0.02, 1, 1000, 0, 0, 0.10, 0.0001};
            config_.rules["ag2612"] = InstrumentRule{1.0, 1, 15, 0, 0, 0.12, 0.0001};
            config_.rules["ad2605"] = InstrumentRule{1.0, 1, 5, 0, 0, 0.10, 0.0001};
        }
    }

    bool login() override {
        state_ = SessionState::READY;
        ordersSinceLogin_ = 0;
        return true;
    }

    void logout() override {
        state_ = SessionState::DOWN;
    }

    bool subscribe(const std::vector<std::string>& instruments) override {
        if (state_ != SessionState::READY) {
            return false;
        }
        for (const auto& instrument : instruments) {
            subscribed_[instrument] = true;
        }
        return true;
    }

    void feedTick(const Tick& tick) override {
        if (state_ != SessionState::READY || !subscribed_.count(tick.instrumentId)) {
            return;
        }
        Book& book = books_[tick.instrumentId];
        const double jitter = jitterTicks() * config_.tickSize;
        for (int i = 0; i < Book::DEPTH; i++) {
            double bid = tick.bidPrices[i] > 0 ? tick.bidPrices[i] : (i == 0 ? tick.bidPrice : 0);
            double ask = tick.askPrices[i] > 0 ? tick.askPrices[i] : (i == 0 ? tick.askPrice : 0);
            int bidQty = tick.bidQtys[i] > 0 ? tick.bidQtys[i] : (i == 0 ? tick.bidQty : 0);
            int askQty = tick.askQtys[i] > 0 ? tick.askQtys[i] : (i == 0 ? tick.askQty : 0);
            book.bidPrices[i] = bid > 0 ? bid + jitter : 0;
            book.askPrices[i] = ask > 0 ? ask + jitter : 0;
            book.bidQtys[i] = std::max(0, bidQty);
            book.askQtys[i] = std::max(0, askQty);
        }
        book.bid = book.bidPrices[0];
        book.bidQty = book.bidQtys[0];
        book.ask = book.askPrices[0];
        book.askQty = book.askQtys[0];
        if (book.bid > 0 && book.ask > 0 && book.bid >= book.ask) {
            const double mid = (book.bid + book.ask) / 2.0;
            book.bid = mid - config_.tickSize / 2.0;
            book.ask = mid + config_.tickSize / 2.0;
            book.bidPrices[0] = book.bid;
            book.askPrices[0] = book.ask;
        }
        book.last = tick.lastPrice > 0 ? tick.lastPrice + jitter
            : (book.bid > 0 && book.ask > 0 ? (book.bid + book.ask) / 2.0 : 0);
        book.timestampNanos = tick.timestampNanos;
        triggerConditional(tick.instrumentId);
        processResting(tick.instrumentId);
    }

    OrderReport placeOrder(const OrderRequest& request) override {
        OrderReport ack;
        ack.clientOrderId = request.clientOrderId;
        ack.requestId = request.requestId;
        ack.strategyKey = request.strategyKey;
        ack.instrumentId = request.instrumentId;
        ack.remainingQty = request.qty;
        if (state_ != SessionState::READY) {
            ack.status = "REJECTED";
            ack.reason = "session not ready";
            return ack;
        }
        if (request.qty <= 0) {
            ack.status = "REJECTED";
            ack.reason = "qty must be positive";
            return ack;
        }
        const InstrumentRule& rule = ruleFor(request.instrumentId);
        if (rule.lotSize > 1 && request.qty % rule.lotSize != 0) {
            ack.status = "REJECTED";
            ack.reason = "qty is not a multiple of lot size " + std::to_string(rule.lotSize);
            schedule(ack, latencyMs());
            return ack;
        }
        if (!request.market && rule.tickSize > 0) {
            const double remainder = std::fabs(request.price
                - std::round(request.price / rule.tickSize) * rule.tickSize);
            if (remainder > rule.tickSize / 100.0) {
                ack.status = "REJECTED";
                ack.reason = "price is not aligned to tick " + std::to_string(rule.tickSize);
                schedule(ack, latencyMs());
                return ack;
            }
        }
        if (!request.market && rule.upperLimit > 0 && request.price > rule.upperLimit) {
            ack.status = "REJECTED";
            ack.reason = "price above upper limit";
            schedule(ack, latencyMs());
            return ack;
        }
        if (!request.market && rule.lowerLimit > 0 && request.price < rule.lowerLimit) {
            ack.status = "REJECTED";
            ack.reason = "price below lower limit";
            schedule(ack, latencyMs());
            return ack;
        }
        if (config_.rejectRate > 0 && uniform01() < config_.rejectRate) {
            ack.status = "REJECTED";
            ack.reason = "simulated random reject";
            schedule(ack, latencyMs());
            return ack;
        }

        Working working;
        working.request = request;
        working.remaining = request.qty;
        working.active = true;
        if (request.contingentCondition != "IMMEDIATE") {
            conditional_.emplace(request.clientOrderId, working);
            ack.status = "SENT";
            return ack;
        }
        working_.emplace(request.clientOrderId, working);
        ack.status = "SENT";
        ordersSinceLogin_++;
        scheduleWork(request.clientOrderId, latencyMs(), false);
        if (config_.disconnectAfterOrders > 0
            && ordersSinceLogin_ >= config_.disconnectAfterOrders) {
            state_ = SessionState::DOWN;
        }
        return ack;
    }

    OrderReport cancelOrder(std::uint64_t clientOrderId) override {
        OrderReport report;
        report.clientOrderId = clientOrderId;
        auto condIt = conditional_.find(clientOrderId);
        if (condIt != conditional_.end()) {
            report.instrumentId = condIt->second.request.instrumentId;
            report.remainingQty = condIt->second.remaining;
            report.status = "CANCELED";
            report.reason = "conditional canceled";
            conditional_.erase(condIt);
            schedule(report, latencyMs());
            return report;
        }
        auto it = working_.find(clientOrderId);
        if (it == working_.end() || !it->second.active) {
            report.status = "REJECTED";
            report.reason = "unknown or inactive order";
            return report;
        }
        it->second.active = false;
        report.instrumentId = it->second.request.instrumentId;
        report.filledQty = it->second.filled;
        report.remainingQty = it->second.remaining;
        report.avgPrice = average(it->second);
        report.status = "CANCELED";
        report.reason = "canceled";
        schedule(report, latencyMs());
        return report;
    }

    AccountSnapshot queryAccount() override {
        double unrealized = 0;
        double margin = 0;
        for (const auto& [instrument, position] : positions_) {
            const InstrumentRule& rule = ruleFor(instrument);
            auto bookIt = books_.find(instrument);
            const double mark = bookIt != books_.end() && bookIt->second.last > 0
                ? bookIt->second.last : averageMark(position, rule.multiplier);
            unrealized += mark * position.longQty * rule.multiplier - position.longCost;
            unrealized += position.shortCost - mark * position.shortQty * rule.multiplier;
            margin += (position.longQty + position.shortQty) * mark
                * rule.multiplier * rule.marginRate;
        }
        const double balance = config_.initialBalance + realizedPnl_ + unrealized - fees_;
        return AccountSnapshot{"SIM-CTP", balance, balance - margin, margin, fees_};
    }

    std::vector<PositionSnapshot> queryPositions() override {
        std::vector<PositionSnapshot> out;
        for (const auto& [instrument, position] : positions_) {
            const InstrumentRule& rule = ruleFor(instrument);
            const double longAvg = position.longQty == 0 ? 0
                : position.longCost / (position.longQty * rule.multiplier);
            const double shortAvg = position.shortQty == 0 ? 0
                : position.shortCost / (position.shortQty * rule.multiplier);
            out.push_back(PositionSnapshot{instrument, position.longQty, position.shortQty,
                position.longQty > 0 ? longAvg : shortAvg});
        }
        return out;
    }

    double settle() {
        double unrealized = 0;
        for (auto& [instrument, position] : positions_) {
            const InstrumentRule& rule = ruleFor(instrument);
            auto bookIt = books_.find(instrument);
            const double mark = bookIt != books_.end() && bookIt->second.last > 0
                ? bookIt->second.last : averageMark(position, rule.multiplier);
            unrealized += mark * position.longQty * rule.multiplier - position.longCost;
            unrealized += position.shortCost - mark * position.shortQty * rule.multiplier;
            position.longCost = mark * position.longQty * rule.multiplier;
            position.shortCost = mark * position.shortQty * rule.multiplier;
        }
        realizedPnl_ += unrealized;
        settlementCount_++;
        return unrealized;
    }

    SessionState state() const override {
        return state_;
    }

    void setReportHandler(ReportHandler handler) override {
        handler_ = std::move(handler);
    }

    void poll() override {
        processPendingWork();
        const auto now = std::chrono::steady_clock::now();
        while (!events_.empty() && events_.front().due <= now) {
            auto event = std::move(events_.front());
            events_.pop_front();
            if (handler_) {
                handler_(event.report);
            }
        }
    }

    struct Book {
        static constexpr int DEPTH = 5;
        double bid{};
        int bidQty{};
        double ask{};
        int askQty{};
        double last{};
        std::uint64_t timestampNanos{};
        double bidPrices[DEPTH]{};
        int bidQtys[DEPTH]{};
        double askPrices[DEPTH]{};
        int askQtys[DEPTH]{};
    };

    struct Working {
        OrderRequest request;
        int filled{};
        int remaining{};
        double filledAmount{};
        bool active{};
    };
    const std::map<std::string, Book>& books() const {
        return books_;
    }

    const std::map<std::uint64_t, Working>& working() const {
        return working_;
    }

    const std::map<std::uint64_t, Working>& conditional() const {
        return conditional_;
    }


private:
    struct Event {
        std::chrono::steady_clock::time_point due;
        OrderReport report;
        bool operator<(const Event& other) const {
            return due > other.due;
        }
    };

    struct Position {
        int longQty{};
        int shortQty{};
        double longCost{};
        double shortCost{};
    };

    void schedule(const OrderReport& report, int delayMs) {
        events_.push_back(Event{std::chrono::steady_clock::now()
            + std::chrono::milliseconds(delayMs), report});
        std::sort(events_.begin(), events_.end(),
            [](const Event& a, const Event& b) { return a.due < b.due; });
    }

    void scheduleWork(std::uint64_t clientOrderId, int delayMs, bool fromTick) {
        // The actual matching happens in pollWork, scheduled through events.
        const auto due = std::chrono::steady_clock::now() + std::chrono::milliseconds(delayMs);
        pendingWork_.push_back({due, clientOrderId, fromTick});
        std::sort(pendingWork_.begin(), pendingWork_.end(),
            [](const PendingWork& a, const PendingWork& b) { return a.due < b.due; });
    }

    void processPendingWork() {
        const auto now = std::chrono::steady_clock::now();
        while (!pendingWork_.empty() && pendingWork_.front().due <= now) {
            auto item = pendingWork_.front();
            pendingWork_.pop_front();
            if (item.fromTick) {
                continue;
            }
            match(item.clientOrderId);
        }
    }

    void processResting(const std::string& instrumentId) {
        for (auto& [id, working] : working_) {
            if (!working.active || working.remaining <= 0
                || working.request.instrumentId != instrumentId) {
                continue;
            }
            if (working.request.market || crosses(working)) {
                if (config_.restingFillProbability >= 1.0
                    || uniform01() <= config_.restingFillProbability) {
                    match(id);
                }
            }
        }
    }

    void triggerConditional(const std::string& instrumentId) {
        auto bookIt = books_.find(instrumentId);
        if (bookIt == books_.end()) {
            return;
        }
        const Book& book = bookIt->second;
        for (auto it = conditional_.begin(); it != conditional_.end();) {
            Working& working = it->second;
            if (working.request.instrumentId != instrumentId) {
                ++it;
                continue;
            }
            const std::string& condition = working.request.contingentCondition;
            bool triggered = false;
            if (condition == "LAST_GE") {
                triggered = book.last >= working.request.stopPrice;
            } else if (condition == "LAST_LE") {
                triggered = book.last <= working.request.stopPrice;
            } else if (condition == "ASK_LE") {
                triggered = book.ask <= working.request.stopPrice;
            } else if (condition == "BID_GE") {
                triggered = book.bid >= working.request.stopPrice;
            }
            if (triggered) {
                const auto id = it->first;
                working_.emplace(id, working);
                it = conditional_.erase(it);
                scheduleWork(id, latencyMs(), false);
            } else {
                ++it;
            }
        }
    }

    bool crosses(const Working& working) const {
        auto it = books_.find(working.request.instrumentId);
        if (it == books_.end()) {
            return false;
        }
        const Book& book = it->second;
        if (working.request.side == Side::BUY) {
            for (int i = 0; i < Book::DEPTH; i++) {
                if (book.askQtys[i] > 0 && book.askPrices[i] > 0
                    && working.request.price >= book.askPrices[i]) {
                    return true;
                }
            }
            return false;
        }
        for (int i = 0; i < Book::DEPTH; i++) {
            if (book.bidQtys[i] > 0 && book.bidPrices[i] > 0
                && working.request.price <= book.bidPrices[i]) {
                return true;
            }
        }
        return false;
    }

    void match(std::uint64_t clientOrderId) {
        auto it = working_.find(clientOrderId);
        if (it == working_.end() || !it->second.active) {
            return;
        }
        Working& working = it->second;
        auto bookIt = books_.find(working.request.instrumentId);
        if (bookIt == books_.end()) {
            reject(working, "no market data");
            return;
        }
        Book& book = bookIt->second;
        const bool buy = working.request.side == Side::BUY;
        int available = 0;
        for (int i = 0; i < Book::DEPTH; i++) {
            const double price = buy ? book.askPrices[i] : book.bidPrices[i];
            const int qty = buy ? book.askQtys[i] : book.bidQtys[i];
            if (qty <= 0 || price <= 0) {
                continue;
            }
            if (working.request.market
                || (buy ? working.request.price >= price : working.request.price <= price)) {
                available += qty;
            }
        }
        if (available <= 0) {
            if (!working.request.market && working.request.timeInForce == "DAY") {
                working.active = true;
            } else {
                finish(working, "CANCELED", "no liquidity");
            }
            return;
        }
        if (working.request.timeInForce == "FOK" && available < working.remaining) {
            finish(working, "CANCELED", "FOK not fully fillable");
            return;
        }
        if (!config_.partialFill && available < working.remaining) {
            finish(working, "CANCELED", "insufficient liquidity (no partial fill)");
            return;
        }

        int remaining = working.remaining;
        for (int i = 0; i < Book::DEPTH && remaining > 0; i++) {
            double& price = buy ? book.askPrices[i] : book.bidPrices[i];
            int& qty = buy ? book.askQtys[i] : book.bidQtys[i];
            if (qty <= 0 || price <= 0) {
                continue;
            }
            if (!working.request.market
                && (buy ? working.request.price < price : working.request.price > price)) {
                break;
            }
            const int fill = std::min(remaining, qty);
            qty -= fill;
            remaining -= fill;
            working.filled += fill;
            working.filledAmount += price * fill;
            applyFill(working.request.instrumentId, buy ? Side::BUY : Side::SELL, price, fill);
        }
        working.remaining = remaining;
        book.bid = book.bidPrices[0];
        book.bidQty = book.bidQtys[0];
        book.ask = book.askPrices[0];
        book.askQty = book.askQtys[0];

        if (working.remaining == 0) {
            finish(working, "FILLED", "");
        } else if (working.request.timeInForce == "FAK"
            || working.request.timeInForce == "IOC") {
            finish(working, "CANCELED", "remainder canceled");
        } else {
            OrderReport partial;
            partial.clientOrderId = working.request.clientOrderId;
            partial.requestId = working.request.requestId;
            partial.strategyKey = working.request.strategyKey;
            partial.instrumentId = working.request.instrumentId;
            partial.status = "PARTIAL";
            partial.filledQty = working.filled;
            partial.remainingQty = working.remaining;
            partial.avgPrice = average(working);
            schedule(partial, latencyMs());
            working.active = true;
        }
    }

    void reject(Working& working, const std::string& reason) {
        finish(working, "REJECTED", reason);
    }

    void finish(Working& working, const std::string& status, const std::string& reason) {
        working.active = false;
        OrderReport report;
        report.clientOrderId = working.request.clientOrderId;
        report.requestId = working.request.requestId;
        report.strategyKey = working.request.strategyKey;
        report.instrumentId = working.request.instrumentId;
        report.status = status;
        report.filledQty = working.filled;
        report.remainingQty = working.remaining;
        report.avgPrice = average(working);
        report.reason = reason;
        schedule(report, latencyMs());
    }

    void applyFill(const std::string& instrumentId, Side side, double price, int qty) {
        const InstrumentRule& rule = ruleFor(instrumentId);
        const double multiplier = rule.multiplier;
        const double fee = std::abs(price * qty * multiplier) * rule.feeRate;
        Position& position = positions_[instrumentId];
        int remaining = qty;
        if (side == Side::BUY) {
            const int closed = std::min(remaining, position.shortQty);
            if (closed > 0) {
                const double shortAvg = position.shortCost / (position.shortQty * multiplier);
                realizedPnl_ += (shortAvg - price) * closed * multiplier;
                position.shortCost -= shortAvg * closed * multiplier;
                position.shortQty -= closed;
                remaining -= closed;
            }
            if (remaining > 0) {
                position.longQty += remaining;
                position.longCost += price * remaining * multiplier;
            }
        } else {
            const int closed = std::min(remaining, position.longQty);
            if (closed > 0) {
                const double longAvg = position.longCost / (position.longQty * multiplier);
                realizedPnl_ += (price - longAvg) * closed * multiplier;
                position.longCost -= longAvg * closed * multiplier;
                position.longQty -= closed;
                remaining -= closed;
            }
            if (remaining > 0) {
                position.shortQty += remaining;
                position.shortCost += price * remaining * multiplier;
            }
        }
        fees_ += fee;
    }

    const InstrumentRule& ruleFor(const std::string& instrumentId) const {
        auto it = config_.rules.find(instrumentId);
        if (it != config_.rules.end()) {
            return it->second;
        }
        static const InstrumentRule fallback{};
        return fallback;
    }

    int ordersSinceLogin_{};

    static double average(const Working& working) {
        return working.filled == 0 ? 0 : working.filledAmount / working.filled;
    }

    int latencyMs() {
        std::uniform_int_distribution<int> d(config_.latencyP50Ms,
            std::max(config_.latencyP50Ms, config_.latencyP99Ms));
        return d(rng_);
    }

    double jitterTicks() {
        if (config_.jitterTicks <= 0) {
            return 0;
        }
        std::uniform_real_distribution<double> d(-config_.jitterTicks, config_.jitterTicks);
        return d(rng_);
    }

    double uniform01() {
        std::uniform_real_distribution<double> d(0.0, 1.0);
        return d(rng_);
    }

    struct PendingWork {
        std::chrono::steady_clock::time_point due;
        std::uint64_t clientOrderId;
        bool fromTick;
    };

    SimExchangeConfig config_;
    std::mt19937_64 rng_;
    SessionState state_{SessionState::DOWN};
    std::map<std::string, bool> subscribed_;
    std::map<std::string, Book> books_;
    std::map<std::uint64_t, Working> working_;
    std::map<std::uint64_t, Working> conditional_;
    std::deque<Event> events_;
    std::deque<PendingWork> pendingWork_;
    ReportHandler handler_;
    std::map<std::string, Position> positions_;
    double balance_{};
    double fees_{};
    double realizedPnl_{};
    int settlementCount_{};

    static double averageMark(const Position& position, int multiplier) {
        const int qty = position.longQty + position.shortQty;
        if (qty == 0) return 0;
        return (position.longCost + position.shortCost) / (qty * multiplier);
    }
};

}  // namespace qf
