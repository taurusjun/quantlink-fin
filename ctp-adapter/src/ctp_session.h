#pragma once

#include <algorithm>
#include <cstdint>
#include <functional>
#include <map>
#include <string>
#include <vector>

namespace qf {

enum class SessionState {
    DOWN,
    CONNECTING,
    AUTHENTICATED,
    READY
};

enum class Side {
    BUY,
    SELL
};

struct Tick {
    static constexpr int DEPTH = 5;
    std::string instrumentId;
    std::string exchange;
    double bidPrice{};
    int bidQty{};
    double askPrice{};
    int askQty{};
    double lastPrice{};
    double openInterest{};
    int volume{};
    std::uint64_t timestampNanos{};
    double bidPrices[DEPTH]{};
    int bidQtys[DEPTH]{};
    double askPrices[DEPTH]{};
    int askQtys[DEPTH]{};
};

struct OrderRequest {
    std::uint64_t clientOrderId{};
    std::string requestId;
    std::string strategyKey;
    std::string instrumentId;
    Side side{Side::BUY};
    std::string offsetFlag{"OPEN"};
    double price{};
    int qty{};
    bool market{false};
    std::string timeInForce{"DAY"};
    double stopPrice{0.0};
    std::string contingentCondition{"IMMEDIATE"};
    std::string exchangeId;
    // P0-05: deployment context echoed back on every report.
    std::uint64_t deploymentId{0};
    std::uint64_t deploymentGeneration{0};
    std::uint64_t orderEpoch{0};
    std::string routeId;
    std::string environment{"SHADOW"};
};

struct OrderReport {
    std::uint64_t clientOrderId{};
    std::string requestId;
    std::string strategyKey;
    std::string instrumentId;
    std::string orderSysId;
    std::string status;
    int filledQty{};
    int remainingQty{};
    double avgPrice{};
    std::string reason;
    std::uint64_t deploymentId{0};
    std::uint64_t deploymentGeneration{0};
    std::uint64_t orderEpoch{0};
    std::string routeId;
    std::string environment{"SHADOW"};
};

using ReportHandler = std::function<void(const OrderReport&)>;

struct TradeReport {
    std::uint64_t clientOrderId{};
    std::string requestId;
    std::string strategyKey;
    std::string instrumentId;
    std::string tradeId;
    Side side{Side::BUY};
    double price{};
    int qty{};
    long timestampNanos{};
    std::uint64_t deploymentId{0};
    std::uint64_t deploymentGeneration{0};
    std::uint64_t orderEpoch{0};
    std::string routeId;
    std::string environment{"SHADOW"};
};

using TickHandler = std::function<void(const Tick&)>;
using TradeHandler = std::function<void(const TradeReport&)>;

struct AccountSnapshot {
    std::string accountId;
    double balance{};
    double available{};
    double margin{};
    double commission{};
    double deposit{};
    double withdraw{};
};

struct FeeRateSnapshot {
    std::string instrumentId;
    std::string exchangeId;
    double openRatioByMoney{};
    double openRatioByVolume{};
    double closeRatioByMoney{};
    double closeRatioByVolume{};
    double closeTodayRatioByMoney{};
    double closeTodayRatioByVolume{};
};

struct MarginRateSnapshot {
    std::string instrumentId;
    std::string exchangeId;
    std::string hedgeFlag;
    double longMarginRatioByMoney{};
    double longMarginRatioByVolume{};
    double shortMarginRatioByMoney{};
    double shortMarginRatioByVolume{};
    bool isRelative{};
};

struct PositionSnapshot {
    std::string instrumentId;
    int longQty{};
    int shortQty{};
    double avgPrice{};
    double longAvgPrice{};
    double shortAvgPrice{};
    int todayLong{};
    int todayShort{};
    int yesterdayLong{};
    int yesterdayShort{};
    double settlementPrice{};
};

struct OrderSnapshot {
    std::uint64_t clientOrderId{};
    std::string instrumentId;
    std::string exchangeId;
    std::string orderSysId;
    std::string status;
    double price{};
    int qty{};
    int filledQty{};
    int remainingQty{};
    std::string tradingDay;
};

struct TradeSnapshot {
    std::uint64_t clientOrderId{};
    std::string tradeId;
    std::string instrumentId;
    std::string exchangeId;
    Side side{Side::BUY};
    double price{};
    int qty{};
    std::string tradingDay;
};

/**
 * Transport-neutral CTP session. The real implementation wraps the CTP
 * trader/market-data APIs; the simulation implementation is used outside
 * trading hours and in CI.
 */
class CtpSession {
public:
    using AccountQueryCallback =
        std::function<void(bool ok, const AccountSnapshot& account, const std::string& error)>;
    using PositionsQueryCallback = std::function<void(
        bool ok, const std::vector<PositionSnapshot>& positions, const std::string& error)>;
    using OrdersQueryCallback = std::function<void(
        bool ok, const std::vector<OrderSnapshot>& orders, const std::string& error)>;
    using TradesQueryCallback = std::function<void(
        bool ok, const std::vector<TradeSnapshot>& trades, const std::string& error)>;

    virtual void queryDepthMarketData(const std::vector<std::string>&) {}
    virtual std::vector<FeeRateSnapshot> queryFeeRates(const std::vector<std::string>&) {
        return {};
    }
    virtual std::vector<MarginRateSnapshot> queryMarginRates(
        const std::vector<std::string>&) {
        return {};
    }
public:
    virtual ~CtpSession() = default;
    virtual bool login() = 0;
    virtual void logout() = 0;
    virtual bool subscribe(const std::vector<std::string>& instruments) = 0;
    /**
     * Re-arm the venue market-data session after a silent front disconnect.
     * Implementations that do not use a separate MD front return true.
     */
    virtual bool ensureMarketData() { return true; }
    virtual OrderReport placeOrder(const OrderRequest& request) = 0;
    virtual OrderReport cancelOrder(std::uint64_t clientOrderId) = 0;
    virtual AccountSnapshot queryAccount() = 0;
    virtual std::vector<PositionSnapshot> queryPositions() = 0;
    virtual std::vector<OrderSnapshot> queryOrders() {
        return {};
    }
    virtual std::vector<TradeSnapshot> queryTrades() {
        return {};
    }
    // Async query API: implementations return the session request id (>0) or 0
    // when the callback was invoked immediately (or the request failed).
    virtual std::uint64_t queryAccountAsync(AccountQueryCallback callback) {
        callback(true, queryAccount(), "");
        return 0;
    }
    virtual std::uint64_t queryPositionsAsync(PositionsQueryCallback callback) {
        callback(true, queryPositions(), "");
        return 0;
    }
    virtual std::uint64_t queryOrdersAsync(OrdersQueryCallback callback) {
        callback(true, queryOrders(), "");
        return 0;
    }
    virtual std::uint64_t queryTradesAsync(TradesQueryCallback callback) {
        callback(true, queryTrades(), "");
        return 0;
    }
    virtual void cancelQuery(std::uint64_t) {}
    /**
     * Venue trading day, from the CTP trader API after login. Empty means the
     * session is not ready to attribute fills/dedup.
     */
    virtual std::string tradingDay() const { return ""; }
    virtual SessionState state() const = 0;

    /** CTP FrontID/SessionID or a synthetic value; used as sourceSessionId. */
    virtual std::uint64_t sourceSessionId() const { return 1; }

    // Optional simulation hooks. Live CTP ignores them.
    virtual void feedTick(const Tick&) {
    }

    virtual void setReportHandler(ReportHandler) {
    }

    virtual void setTickHandler(TickHandler) {
    }

    virtual void setTradeHandler(TradeHandler) {
    }

    virtual void poll() {
    }

    /** P0-07: flush deferred order metadata from the poll loop. */
    virtual void flushOrderMetaIfDirty() {
    }
};

class SimCtpSession final : public CtpSession {
public:
    explicit SimCtpSession(double balance = 1'000'000.0) : balance_(balance) {
    }

    bool login() override {
        state_ = SessionState::READY;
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
            subscribed_.push_back(instrument);
        }
        return true;
    }

    OrderReport placeOrder(const OrderRequest& request) override {
        OrderReport report;
        report.clientOrderId = request.clientOrderId;
        report.instrumentId = request.instrumentId;
        if (state_ != SessionState::READY) {
            report.status = "REJECTED";
            report.reason = "session not ready";
            report.remainingQty = request.qty;
            return report;
        }
        report.status = "FILLED";
        report.filledQty = request.qty;
        report.avgPrice = request.price;
        auto& position = positions_[request.instrumentId];
        if (request.side == Side::BUY) {
            position.first += request.qty;
            balance_ -= request.price * request.qty;
        } else {
            position.second += request.qty;
            balance_ += request.price * request.qty;
        }
        position.first = std::max(0, position.first);
        lastOrderId_ = request.clientOrderId;
        return report;
    }

    OrderReport cancelOrder(std::uint64_t clientOrderId) override {
        OrderReport report;
        report.clientOrderId = clientOrderId;
        report.status = clientOrderId == lastOrderId_ ? "CANCELED" : "REJECTED";
        report.reason = clientOrderId == lastOrderId_ ? "" : "unknown order";
        return report;
    }

    AccountSnapshot queryAccount() override {
        return AccountSnapshot{"SIM-CTP", balance_, balance_, 0, 0};
    }

    std::vector<PositionSnapshot> queryPositions() override {
        std::vector<PositionSnapshot> out;
        for (const auto& [instrument, qty] : positions_) {
            out.push_back(PositionSnapshot{instrument, qty.first, qty.second, 0});
        }
        return out;
    }

    SessionState state() const override {
        return state_;
    }

    const std::vector<std::string>& subscribed() const {
        return subscribed_;
    }

private:
    SessionState state_{SessionState::DOWN};
    double balance_{};
    std::uint64_t lastOrderId_{};
    std::vector<std::string> subscribed_;
    std::map<std::string, std::pair<int, int>> positions_;
};

}  // namespace qf
