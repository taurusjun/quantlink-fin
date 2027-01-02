#pragma once

#include "ctp_log.h"

#ifdef QF_WITH_CTP

#include "ctp_config.h"
#include "ctp_order_semantics.h"
#include "ctp_runtime.h"
#include "ctp_session.h"
#include "price_sanitize.h"

#include <ThostFtdcMdApi.h>
#include <ThostFtdcTraderApi.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <ctime>
#include <fstream>
#include <sstream>
#include <cstring>
#include <iostream>
#include <map>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <vector>

namespace qf {

/**
 * Minimal CTP trader + market-data session.
 *
 * Scope: login/authentication/settlement, MD subscription, 1 order/cancel,
 * account and position query. Callbacks only update local state or print;
 * the Aeron/SBE layer will enqueue them in a later step.
 */
class CtpLiveSession final : public qf::CtpSession {
public:
    explicit CtpLiveSession(qf::CtpConfig config)
        : config_(std::move(config)) {
        loadOrderMeta();
    }

    ~CtpLiveSession() override {
        logout();
    }

    bool login() override {
        state_ = SessionState::CONNECTING;
#ifdef QF_CTP_LEGACY_API
        trader_ = CThostFtdcTraderApi::CreateFtdcTraderApi("./ctp_flow/");
#else
        trader_ = CThostFtdcTraderApi::CreateFtdcTraderApi("./ctp_flow/", config_.productionMode);
#endif
        if (trader_ == nullptr) {
            return false;
        }
        traderSpi_ = new TraderSpi(*this);
        trader_->RegisterSpi(traderSpi_);
        trader_->SubscribePrivateTopic(THOST_TERT_QUICK);
        trader_->SubscribePublicTopic(THOST_TERT_QUICK);
        trader_->RegisterFront(const_cast<char*>(config_.frontAddrTrader.c_str()));
        trader_->Init();

        std::unique_lock<std::mutex> lock(mutex_);
        return cv_.wait_for(lock, std::chrono::seconds(20),
            [this] { return state_ == SessionState::READY || state_ == SessionState::DOWN; })
            && state_ == SessionState::READY;
    }

    void logout() override {
        if (md_ != nullptr) {
            md_->Release();
            md_ = nullptr;
        }
        if (trader_ != nullptr) {
            trader_->Release();
            trader_ = nullptr;
        }
        state_ = SessionState::DOWN;
    }

    bool subscribe(const std::vector<std::string>& instruments) override {
        instruments_ = instruments;
        return startMarketData(true);
    }

    /**
     * Runtime watchdog entry point. It must never block the order/tick loop:
     * create/login in the MD API callback threads, then return immediately.
     */
    bool ensureMarketData() override {
        if (state_ != SessionState::READY) {
            return false;
        }
        const auto now = std::chrono::steady_clock::now();
        if (mdReady_) {
            // Only pushed ticks refresh the silence deadline; fallback query
            // responses are tracked separately and must not mask silence.
            if (mdSilence_.shouldRebuild(now, std::chrono::seconds(5),
                                         std::chrono::seconds(10), tradingTime())) {
                qf::log::warn("ctp.md.session_rebuild", {{"message", "MD push tick silent for >5s; rebuilding MD session"}});
                mdSilence_.onRebuild(now);
                mdReady_ = false;
                startMarketData(false);
            }
            return true;
        }
        if (md_ != nullptr && now - mdStartedAt_ < std::chrono::seconds(30)) {
            return true; // login/subscription still in flight
        }
        startMarketData(false);
        return md_ != nullptr;
    }

    TimePoint lastMdPushTime() const {
        const auto ns = mdSilence_.lastPushNs();
        return ns < 0 ? TimePoint{} : TimePoint(std::chrono::nanoseconds(ns));
    }
    TimePoint lastMdQueryResponseTime() const {
        const auto ns = mdSilence_.lastQueryResponseNs();
        return ns < 0 ? TimePoint{} : TimePoint(std::chrono::nanoseconds(ns));
    }

    bool startMarketData(bool wait) {
        if (state_ != SessionState::READY) {
            return false;
        }
        if (mdReady_) {
            return true;
        }
        if (md_ != nullptr) {
            md_->Release();
            md_ = nullptr;
        }
        if (mdSpi_ != nullptr) {
            delete mdSpi_;
            mdSpi_ = nullptr;
        }
#ifdef QF_CTP_LEGACY_API
        md_ = CThostFtdcMdApi::CreateFtdcMdApi("./ctp_md_flow/", false, false);
#else
        md_ = CThostFtdcMdApi::CreateFtdcMdApi("./ctp_md_flow/", false, false, config_.productionMode);
#endif
        if (md_ == nullptr) {
            return false;
        }
        mdSpi_ = new MdSpi(*this);
        md_->RegisterSpi(mdSpi_);
        md_->RegisterFront(const_cast<char*>(config_.frontAddrMd.c_str()));
        md_->Init();
        mdStartedAt_ = std::chrono::steady_clock::now();
        mdSilence_.onSessionStart(mdStartedAt_);

        if (!wait) {
            return true;
        }
        std::unique_lock<std::mutex> lock(mutex_);
        cv_.wait_for(lock, std::chrono::seconds(10),
            [this] { return mdReady_ || state_ == SessionState::DOWN; });
        return mdReady_;
    }

    OrderReport placeOrder(const OrderRequest& request) override {
        OrderReport report;
        report.clientOrderId = request.clientOrderId;
        report.requestId = request.requestId;
        report.strategyKey = request.strategyKey;
        report.instrumentId = request.instrumentId;
        report.deploymentId = request.deploymentId;
        report.deploymentGeneration = request.deploymentGeneration;
        report.orderEpoch = request.orderEpoch;
        report.routeId = request.routeId;
        report.environment = request.environment;
        if (state_ != SessionState::READY || trader_ == nullptr) {
            report.status = "REJECTED";
            report.reason = "session not ready";
            report.remainingQty = request.qty;
            return report;
        }
        CThostFtdcInputOrderField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        copy(field.UserID, config_.investorId);
        copy(field.InstrumentID, request.instrumentId);
        if (!request.exchangeId.empty()) {
            copy(field.ExchangeID, request.exchangeId);
        }
        copy(field.OrderRef, orderRef(request.clientOrderId));
        CtpOrderMeta meta;
        meta.instrumentId = request.instrumentId;
        meta.exchangeId = request.exchangeId;
        meta.requestId = request.requestId;
        meta.strategyKey = request.strategyKey;
        meta.deploymentId = request.deploymentId;
        meta.deploymentGeneration = request.deploymentGeneration;
        meta.orderEpoch = request.orderEpoch;
        meta.routeId = request.routeId;
        meta.environment = request.environment;
        {
            std::lock_guard<std::mutex> lock(orderMetaMutex_);
            orderMeta_[request.clientOrderId] = meta;
        }
        orderMetaDirty_.store(true, std::memory_order_relaxed);
        field.OrderPriceType = request.market ? THOST_FTDC_OPT_AnyPrice : THOST_FTDC_OPT_LimitPrice;
        field.Direction = request.side == Side::BUY ? THOST_FTDC_D_Buy : THOST_FTDC_D_Sell;
        if (request.offsetFlag == "CLOSE") {
            field.CombOffsetFlag[0] = THOST_FTDC_OF_Close;
        } else if (request.offsetFlag == "CLOSE_TODAY") {
            field.CombOffsetFlag[0] = THOST_FTDC_OF_CloseToday;
        } else if (request.offsetFlag == "CLOSE_YESTERDAY") {
            field.CombOffsetFlag[0] = THOST_FTDC_OF_CloseYesterday;
        } else {
            field.CombOffsetFlag[0] = THOST_FTDC_OF_Open;
        }
        field.CombHedgeFlag[0] = THOST_FTDC_HF_Speculation;
        field.LimitPrice = request.market ? 0 : request.price;
        field.VolumeTotalOriginal = request.qty;
        const OrderTifMapping tif = mapOrderTimeInForce(request.timeInForce, request.qty);
        field.TimeCondition = tif.timeCondition;
        field.VolumeCondition = tif.volumeCondition;
        field.MinVolume = tif.minVolume;
        field.ContingentCondition = THOST_FTDC_CC_Immediately;
        field.ForceCloseReason = THOST_FTDC_FCC_NotForceClose;
        field.IsAutoSuspend = 0;
        field.UserForceClose = 0;
        field.RequestID = nextRequestId();

        const int rc = trader_->ReqOrderInsert(&field, field.RequestID);
        report.status = rc == 0 ? "SENT" : "REJECTED";
        report.reason = rc == 0 ? "" : ("ReqOrderInsert rc=" + std::to_string(rc));
        report.remainingQty = request.qty;
        return report;
    }

    OrderReport cancelOrder(std::uint64_t clientOrderId) override {
        OrderReport report;
        report.clientOrderId = clientOrderId;
        CtpOrderMeta metaCopy;
        bool hasMeta = false;
        {
            std::lock_guard<std::mutex> lock(orderMetaMutex_);
            auto it = orderMeta_.find(clientOrderId);
            if (it != orderMeta_.end()) {
                metaCopy = it->second;
                hasMeta = true;
            }
        }
        if (hasMeta) {
            applyOrderMeta(&metaCopy, report);
        }
        if (state_ != SessionState::READY || trader_ == nullptr) {
            report.status = "REJECTED";
            report.reason = "session not ready";
            return report;
        }
        CThostFtdcInputOrderActionField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        copy(field.UserID, config_.investorId);
        copy(field.OrderRef, orderRef(clientOrderId));
        if (hasMeta) {
            copy(field.InstrumentID, metaCopy.instrumentId);
            copy(field.ExchangeID, metaCopy.exchangeId);
        }
        field.FrontID = hasMeta && metaCopy.frontId > 0
            ? metaCopy.frontId : frontId_;
        field.SessionID = hasMeta && metaCopy.sessionId > 0
            ? metaCopy.sessionId : sessionId_;
        field.ActionFlag = THOST_FTDC_AF_Delete;
        field.RequestID = nextRequestId();
        const int rc = trader_->ReqOrderAction(&field, field.RequestID);
        report.status = rc == 0 ? "SENT" : "REJECTED";
        report.reason = rc == 0 ? "" : ("ReqOrderAction rc=" + std::to_string(rc));
        return report;
    }

    AccountSnapshot queryAccount() override {
        if (state_ != SessionState::READY || trader_ == nullptr) {
            return account_;
        }
        CThostFtdcQryTradingAccountField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        accountReady_ = false;
        trader_->ReqQryTradingAccount(&field, nextRequestId());
        std::unique_lock<std::mutex> lock(mutex_);
        cv_.wait_for(lock, std::chrono::seconds(3), [this] { return accountReady_; });
        return account_;
    }

    static std::string exchangeFor(const std::string& instrument) {
        auto starts = [&](const char* prefix) {
            return instrument.rfind(prefix, 0) == 0;
        };
        if (starts("au") || starts("ag") || starts("rb") || starts("hc")
            || starts("fu") || starts("ru") || starts("bu") || starts("sp")
            || starts("ni") || starts("sn") || starts("cu") || starts("al")
            || starts("zn") || starts("pb")) return "SHFE";
        if (starts("IF") || starts("IH") || starts("IC") || starts("IM")) return "CFFEX";
        if (starts("i") || starts("j") || starts("jm") || starts("a")
            || starts("m") || starts("y") || starts("p") || starts("c")
            || starts("cs") || starts("l") || starts("v") || starts("pp")
            || starts("eg") || starts("eb")) return "DCE";
        if (starts("MA") || starts("TA") || starts("SR") || starts("CF")
            || starts("FG") || starts("SA") || starts("RM") || starts("OI")) return "CZCE";
        return "";
    }

    void queryDepthMarketData(const std::vector<std::string>& instruments) override {
        if (state_ != SessionState::READY || trader_ == nullptr) return;
        for (const auto& instrument : instruments) {
            CThostFtdcQryDepthMarketDataField field;
            std::memset(&field, 0, sizeof(field));
            copy(field.InstrumentID, instrument);
            copy(field.ExchangeID, exchangeFor(instrument));
            trader_->ReqQryDepthMarketData(&field, nextRequestId());
        }
    }

    void emitDepthTick(const CThostFtdcDepthMarketDataField* tick, bool fromPush) {
        const auto receivedAt = SteadyClock::now();
        if (fromPush) {
            mdSilence_.onPush(receivedAt);
        } else {
            mdSilence_.onQueryResponse(receivedAt);
        }
        if (tick == nullptr || !tickHandler_) return;
        Tick snapshot;
        snapshot.instrumentId = tick->InstrumentID;
        snapshot.exchange = exchangeFor(tick->InstrumentID);
        snapshot.lastPrice = quantlink::sanitizeMarketPrice(tick->LastPrice);
        snapshot.openInterest = tick->OpenInterest;
        snapshot.volume = tick->Volume;
        snapshot.timestampNanos = depthTimestampNanos(tick);
        const double bids[] = {tick->BidPrice1, tick->BidPrice2, tick->BidPrice3, tick->BidPrice4, tick->BidPrice5};
        const int bidQtys[] = {tick->BidVolume1, tick->BidVolume2, tick->BidVolume3, tick->BidVolume4, tick->BidVolume5};
        const double asks[] = {tick->AskPrice1, tick->AskPrice2, tick->AskPrice3, tick->AskPrice4, tick->AskPrice5};
        const int askQtys[] = {tick->AskVolume1, tick->AskVolume2, tick->AskVolume3, tick->AskVolume4, tick->AskVolume5};
        for (int i = 0; i < Tick::DEPTH; i++) {
            // DBL_MAX is CTP's "empty level" sentinel; publish 0 instead.
            snapshot.bidPrices[i] = quantlink::sanitizeMarketPrice(bids[i]);
            snapshot.bidQtys[i] = quantlink::sanitizeMarketQty(bidQtys[i]);
            snapshot.askPrices[i] = quantlink::sanitizeMarketPrice(asks[i]);
            snapshot.askQtys[i] = quantlink::sanitizeMarketQty(askQtys[i]);
        }
        snapshot.bidPrice = snapshot.bidPrices[0];
        snapshot.bidQty = snapshot.bidQtys[0];
        snapshot.askPrice = snapshot.askPrices[0];
        snapshot.askQty = snapshot.askQtys[0];
        tickHandler_(snapshot);
    }

    /**
     * The receipt time of a live fill, on the clock the quotes are stamped with. CTP gives the trade
     * time to the second only, and replays the day's fills after a reconnect: one whose trade time is
     * not now has no usable time and gets 0.
     */
    static long liveTradeNanos(const char* tradeTime) {
        int hour = 0, minute = 0, second = 0;
        if (std::sscanf(tradeTime, "%d:%d:%d", &hour, &minute, &second) != 3) return 0;
        const auto now = std::chrono::system_clock::now();
        const std::time_t nowSeconds = std::chrono::system_clock::to_time_t(now);
        std::tm local{};
        localtime_r(&nowSeconds, &local);
        int apart = std::abs(local.tm_hour * 3600 + local.tm_min * 60 + local.tm_sec
                             - (hour * 3600 + minute * 60 + second));
        apart = std::min(apart, 86400 - apart);
        if (apart > 5) return 0;
        return static_cast<long>(
            std::chrono::duration_cast<std::chrono::nanoseconds>(now.time_since_epoch()).count());
    }

    static std::uint64_t depthTimestampNanos(const CThostFtdcDepthMarketDataField* tick) {
        int year = 0, month = 0, day = 0, hour = 0, minute = 0, second = 0;
        if (std::sscanf(tick->ActionDay, "%4d%2d%2d", &year, &month, &day) == 3
            && std::sscanf(tick->UpdateTime, "%d:%d:%d", &hour, &minute, &second) == 3
            && year > 1990 && month >= 1 && month <= 12 && day >= 1 && day <= 31) {
            std::tm tm{};
            tm.tm_year = year - 1900;
            tm.tm_mon = month - 1;
            tm.tm_mday = day;
            tm.tm_hour = hour;
            tm.tm_min = minute;
            tm.tm_sec = second;
            tm.tm_isdst = -1;
            std::time_t seconds = std::mktime(&tm);
            if (seconds > 0) {
                return static_cast<std::uint64_t>(seconds) * 1'000'000'000ULL
                    + static_cast<std::uint64_t>(std::max(0, tick->UpdateMillisec)) * 1'000'000ULL;
            }
        }
        return static_cast<std::uint64_t>(std::time(nullptr)) * 1'000'000'000ULL;
    }

    std::vector<FeeRateSnapshot> queryFeeRates(const std::vector<std::string>& instruments) {
        std::vector<FeeRateSnapshot> result;
        if (state_ != SessionState::READY || trader_ == nullptr) return result;
        for (const auto& instrument : instruments) {
            // CTP query flow control is about one query per second. The old
            // tight loop sent 18 requests back-to-back and silently lost most
            // of them (ReqQry returns -2) while still reporting zero rows.
            std::this_thread::sleep_for(std::chrono::milliseconds(1100));
            CThostFtdcQryInstrumentCommissionRateField field;
            std::memset(&field, 0, sizeof(field));
            copy(field.BrokerID, config_.brokerId);
            copy(field.InvestorID, config_.investorId);
            copy(field.InstrumentID, instrument);
            copy(field.ExchangeID, exchangeFor(instrument));
            {
                std::lock_guard<std::mutex> lock(mutex_);
                feeRates_.clear();
                feeReady_ = false;
            }
            const int rc = trader_->ReqQryInstrumentCommissionRate(
                &field, nextRequestId());
            if (rc != 0) {
                qf::log::error("ctp.query.commission_failed", {
                    {"message", "commission request failed"},
                    {"instrument_id", instrument},
                    {"rc", rc},
                });
                continue;
            }
            std::unique_lock<std::mutex> lock(mutex_);
            cv_.wait_for(lock, std::chrono::seconds(3), [this] { return feeReady_; });
            if (feeReady_) {
                result.insert(result.end(), feeRates_.begin(), feeRates_.end());
            } else {
                qf::log::warn("ctp.query.commission_timeout", {
                    {"message", "commission query timeout"},
                    {"instrument_id", instrument},
                });
            }
        }
        return result;
    }

    std::vector<MarginRateSnapshot> queryMarginRates(const std::vector<std::string>& instruments) {
        std::vector<MarginRateSnapshot> result;
        if (state_ != SessionState::READY || trader_ == nullptr) return result;
        for (const auto& instrument : instruments) {
            std::this_thread::sleep_for(std::chrono::milliseconds(1100));
            CThostFtdcQryInstrumentMarginRateField field;
            std::memset(&field, 0, sizeof(field));
            copy(field.BrokerID, config_.brokerId);
            copy(field.InvestorID, config_.investorId);
            copy(field.InstrumentID, instrument);
            copy(field.ExchangeID, exchangeFor(instrument));
            field.HedgeFlag = THOST_FTDC_HF_Speculation;
            {
                std::lock_guard<std::mutex> lock(mutex_);
                marginRates_.clear();
                marginReady_ = false;
            }
            const int rc = trader_->ReqQryInstrumentMarginRate(&field, nextRequestId());
            if (rc != 0) {
                qf::log::error("ctp.query.margin_failed", {
                    {"message", "margin request failed"},
                    {"instrument_id", instrument},
                    {"rc", rc},
                });
                continue;
            }
            std::unique_lock<std::mutex> lock(mutex_);
            cv_.wait_for(lock, std::chrono::seconds(3), [this] { return marginReady_; });
            if (marginReady_) {
                result.insert(result.end(), marginRates_.begin(), marginRates_.end());
            } else {
                qf::log::warn("ctp.query.margin_timeout", {
                    {"message", "margin query timeout"},
                    {"instrument_id", instrument},
                });
            }
        }
        return result;
    }

    std::vector<PositionSnapshot> queryPositions() override {
        if (state_ != SessionState::READY || trader_ == nullptr) {
            return positions_;
        }
        CThostFtdcQryInvestorPositionField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        {
            std::lock_guard<std::mutex> lock(mutex_);
            positions_.clear();
            positionsReady_ = false;
        }
        trader_->ReqQryInvestorPosition(&field, nextRequestId());
        std::unique_lock<std::mutex> lock(mutex_);
        cv_.wait_for(lock, std::chrono::seconds(5), [this] { return positionsReady_; });
        return positions_;
    }

    std::vector<OrderSnapshot> queryOrders() override {
        if (state_ != SessionState::READY || trader_ == nullptr) {
            return orders_;
        }
        CThostFtdcQryOrderField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        {
            std::lock_guard<std::mutex> lock(mutex_);
            orders_.clear();
            ordersReady_ = false;
        }
        trader_->ReqQryOrder(&field, nextRequestId());
        std::unique_lock<std::mutex> lock(mutex_);
        cv_.wait_for(lock, std::chrono::seconds(5), [this] { return ordersReady_; });
        return orders_;
    }

    std::vector<TradeSnapshot> queryTrades() override {
        if (state_ != SessionState::READY || trader_ == nullptr) {
            return trades_;
        }
        CThostFtdcQryTradeField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        {
            std::lock_guard<std::mutex> lock(mutex_);
            trades_.clear();
            tradesReady_ = false;
        }
        trader_->ReqQryTrade(&field, nextRequestId());
        std::unique_lock<std::mutex> lock(mutex_);
        cv_.wait_for(lock, std::chrono::seconds(5), [this] { return tradesReady_; });
        return trades_;
    }

    std::uint64_t queryAccountAsync(AccountQueryCallback callback) override {
        if (state_ != SessionState::READY || trader_ == nullptr) {
            if (callback) callback(false, AccountSnapshot{}, "session not ready");
            return 0;
        }
        const int reqId = nextRequestId();
        bool busy = false;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (hasPendingLocked(PendingKind::ACCOUNT)) {
                busy = true;
            } else {
                PendingQuery pending;
                pending.kind = PendingKind::ACCOUNT;
                pending.accountCb = std::move(callback);
                pendingQueries_.emplace(reqId, std::move(pending));
                rememberAsyncRequestLocked(reqId);
            }
        }
        if (busy) {
            if (callback) callback(false, AccountSnapshot{}, "query already in flight");
            return 0;
        }
        CThostFtdcQryTradingAccountField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        const int rc = trader_->ReqQryTradingAccount(&field, reqId);
        if (rc != 0) {
            PendingQuery pending;
            {
                std::lock_guard<std::mutex> lock(mutex_);
                auto it = pendingQueries_.find(reqId);
                if (it != pendingQueries_.end()) {
                    pending = std::move(it->second);
                    pendingQueries_.erase(it);
                }
            }
            if (pending.accountCb) {
                pending.accountCb(false, AccountSnapshot{},
                    "ReqQryTradingAccount rc=" + std::to_string(rc));
            }
            return 0;
        }
        return static_cast<std::uint64_t>(reqId);
    }

    std::uint64_t queryPositionsAsync(PositionsQueryCallback callback) override {
        if (state_ != SessionState::READY || trader_ == nullptr) {
            if (callback) callback(false, {}, "session not ready");
            return 0;
        }
        const int reqId = nextRequestId();
        bool busy = false;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (hasPendingLocked(PendingKind::POSITIONS)) {
                busy = true;
            } else {
                PendingQuery pending;
                pending.kind = PendingKind::POSITIONS;
                pending.positionsCb = std::move(callback);
                pendingQueries_.emplace(reqId, std::move(pending));
                rememberAsyncRequestLocked(reqId);
            }
        }
        if (busy) {
            if (callback) callback(false, {}, "query already in flight");
            return 0;
        }
        CThostFtdcQryInvestorPositionField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        const int rc = trader_->ReqQryInvestorPosition(&field, reqId);
        if (rc != 0) {
            PendingQuery pending;
            {
                std::lock_guard<std::mutex> lock(mutex_);
                auto it = pendingQueries_.find(reqId);
                if (it != pendingQueries_.end()) {
                    pending = std::move(it->second);
                    pendingQueries_.erase(it);
                }
            }
            if (pending.positionsCb) {
                pending.positionsCb(false, {},
                    "ReqQryInvestorPosition rc=" + std::to_string(rc));
            }
            return 0;
        }
        return static_cast<std::uint64_t>(reqId);
    }

    std::uint64_t queryOrdersAsync(OrdersQueryCallback callback) override {
        if (state_ != SessionState::READY || trader_ == nullptr) {
            if (callback) callback(false, {}, "session not ready");
            return 0;
        }
        const int reqId = nextRequestId();
        bool busy = false;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (hasPendingLocked(PendingKind::ORDERS)) {
                busy = true;
            } else {
                PendingQuery pending;
                pending.kind = PendingKind::ORDERS;
                pending.ordersCb = std::move(callback);
                pendingQueries_.emplace(reqId, std::move(pending));
                rememberAsyncRequestLocked(reqId);
            }
        }
        if (busy) {
            if (callback) callback(false, {}, "query already in flight");
            return 0;
        }
        CThostFtdcQryOrderField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        const int rc = trader_->ReqQryOrder(&field, reqId);
        if (rc != 0) {
            PendingQuery pending;
            {
                std::lock_guard<std::mutex> lock(mutex_);
                auto it = pendingQueries_.find(reqId);
                if (it != pendingQueries_.end()) {
                    pending = std::move(it->second);
                    pendingQueries_.erase(it);
                }
            }
            if (pending.ordersCb) {
                pending.ordersCb(false, {},
                    "ReqQryOrder rc=" + std::to_string(rc));
            }
            return 0;
        }
        return static_cast<std::uint64_t>(reqId);
    }

    std::uint64_t queryTradesAsync(TradesQueryCallback callback) override {
        if (state_ != SessionState::READY || trader_ == nullptr) {
            if (callback) callback(false, {}, "session not ready");
            return 0;
        }
        const int reqId = nextRequestId();
        bool busy = false;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (hasPendingLocked(PendingKind::TRADES)) {
                busy = true;
            } else {
                PendingQuery pending;
                pending.kind = PendingKind::TRADES;
                pending.tradesCb = std::move(callback);
                pendingQueries_.emplace(reqId, std::move(pending));
                rememberAsyncRequestLocked(reqId);
            }
        }
        if (busy) {
            if (callback) callback(false, {}, "query already in flight");
            return 0;
        }
        CThostFtdcQryTradeField field;
        std::memset(&field, 0, sizeof(field));
        copy(field.BrokerID, config_.brokerId);
        copy(field.InvestorID, config_.investorId);
        const int rc = trader_->ReqQryTrade(&field, reqId);
        if (rc != 0) {
            PendingQuery pending;
            {
                std::lock_guard<std::mutex> lock(mutex_);
                auto it = pendingQueries_.find(reqId);
                if (it != pendingQueries_.end()) {
                    pending = std::move(it->second);
                    pendingQueries_.erase(it);
                }
            }
            if (pending.tradesCb) {
                pending.tradesCb(false, {},
                    "ReqQryTrade rc=" + std::to_string(rc));
            }
            return 0;
        }
        return static_cast<std::uint64_t>(reqId);
    }

    void cancelQuery(std::uint64_t queryId) override {
        if (queryId == 0 || queryId > 0x7fffffffULL) return;
        std::lock_guard<std::mutex> lock(mutex_);
        pendingQueries_.erase(static_cast<int>(queryId));
    }

    SessionState state() const override {
        return state_.load();
    }

    std::string tradingDay() const override {
        if (trader_ == nullptr) return "";
        const char* day = trader_->GetTradingDay();
        return day == nullptr ? "" : std::string(day);
    }

    void setReportHandler(ReportHandler handler) override {
        orderHandler_ = std::move(handler);
    }

    void setTickHandler(TickHandler handler) override {
        tickHandler_ = std::move(handler);
    }

    void setTradeHandler(TradeHandler handler) override {
        tradeHandler_ = std::move(handler);
    }

    /** LocalCTP extension: feed a market snapshot through RegisterFensUserInfo. */
    void feedSnapshot(const std::string& instrument, double bid, double ask, double last,
                      int bidQty, int askQty) {
        if (trader_ == nullptr) {
            return;
        }
        CThostFtdcDepthMarketDataField md;
        std::memset(&md, 0, sizeof(md));
        copy(md.InstrumentID, instrument);
        copy(md.ExchangeID, "INE");
        md.BidPrice1 = bid;
        md.AskPrice1 = ask;
        md.BidVolume1 = bidQty;
        md.AskVolume1 = askQty;
        md.LastPrice = last;
        md.Volume = 10;
        md.UpperLimitPrice = 1e9;
        md.LowerLimitPrice = 0.0;
        md.PreSettlementPrice = last;
        md.SettlementPrice = last;
        md.OpenInterest = 1000;
        trader_->RegisterFensUserInfo(reinterpret_cast<CThostFtdcFensUserInfoField*>(&md));
    }

private:
    static std::string orderStatusText(char status) {
        return orderStatusToReportStatus(status);
    }

    class TraderSpi final : public CThostFtdcTraderSpi {
    public:
        explicit TraderSpi(CtpLiveSession& owner) : owner_(owner) {
        }

        void OnFrontConnected() override {
            CThostFtdcReqAuthenticateField field;
            std::memset(&field, 0, sizeof(field));
            copy(field.BrokerID, owner_.config_.brokerId);
            copy(field.UserID, owner_.config_.investorId);
            copy(field.AppID, owner_.config_.appId);
            copy(field.AuthCode, owner_.config_.authCode);
            owner_.trader_->ReqAuthenticate(&field, owner_.nextRequestId());
        }

        void OnFrontDisconnected(int reason) override {
            qf::log::warn("ctp.session.front_disconnected", {
                {"message", "CTP front disconnected"},
                {"reason", reason},
            });
            owner_.state_ = SessionState::DOWN;
            owner_.cv_.notify_all();
        }

        void OnRspAuthenticate(CThostFtdcRspAuthenticateField*, CThostFtdcRspInfoField* info,
                               int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.session.authenticate_failed", {
                    {"message", "CTP authenticate failed"},
                    {"error_id", info->ErrorID},
                    {"error_msg", info->ErrorMsg},
                });
                owner_.state_ = SessionState::DOWN;
                owner_.cv_.notify_all();
                return;
            }
            CThostFtdcReqUserLoginField field;
            std::memset(&field, 0, sizeof(field));
            copy(field.BrokerID, owner_.config_.brokerId);
            copy(field.UserID, owner_.config_.investorId);
            copy(field.Password, owner_.config_.password);
            copy(field.UserProductInfo, "quantlink-fin");
            owner_.trader_->ReqUserLogin(&field, owner_.nextRequestId());
        }

        void OnRspUserLogin(CThostFtdcRspUserLoginField* login, CThostFtdcRspInfoField* info,
                            int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.session.login_failed", {
                    {"message", "CTP login failed"},
                    {"error_id", info->ErrorID},
                    {"error_msg", info->ErrorMsg},
                });
                owner_.state_ = SessionState::DOWN;
                owner_.cv_.notify_all();
                return;
            }
            owner_.frontId_ = login == nullptr ? 0 : login->FrontID;
            owner_.sessionId_ = login == nullptr ? 0 : login->SessionID;
            owner_.state_ = SessionState::AUTHENTICATED;

            CThostFtdcSettlementInfoConfirmField field;
            std::memset(&field, 0, sizeof(field));
            copy(field.BrokerID, owner_.config_.brokerId);
            copy(field.InvestorID, owner_.config_.investorId);
            owner_.trader_->ReqSettlementInfoConfirm(&field, owner_.nextRequestId());
            for (const auto& instrument : owner_.instruments_) {
                CThostFtdcQryInstrumentField query;
                std::memset(&query, 0, sizeof(query));
                copy(query.InstrumentID, instrument);
                owner_.trader_->ReqQryInstrument(&query, owner_.nextRequestId());
            }
        }

        void OnRspQryInstrument(CThostFtdcInstrumentField* instrument,
                                CThostFtdcRspInfoField* info, int, bool) override {
            if (info == nullptr || info->ErrorID == 0) {
                if (instrument != nullptr && instrument->VolumeMultiple > 0) {
                    owner_.multipliers_[instrument->InstrumentID] =
                        static_cast<double>(instrument->VolumeMultiple);
                }
            }
        }

        void OnRspSettlementInfoConfirm(CThostFtdcSettlementInfoConfirmField*,
                                        CThostFtdcRspInfoField* info, int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.session.settlement_failed", {
                    {"message", "CTP settlement confirm failed"},
                    {"error_id", info->ErrorID},
                });
                owner_.state_ = SessionState::DOWN;
            } else {
                qf::log::info("ctp.session.login_ready", {
                    {"message", "CTP login ready"},
                    {"front_id", owner_.frontId_},
                    {"session_id", owner_.sessionId_},
                });
                CThostFtdcQryOrderField query;
                std::memset(&query, 0, sizeof(query));
                copy(query.BrokerID, owner_.config_.brokerId);
                copy(query.InvestorID, owner_.config_.investorId);
                owner_.trader_->ReqQryOrder(&query, owner_.nextRequestId());
                owner_.state_ = SessionState::READY;
            }
            owner_.cv_.notify_all();
        }

        void OnRspError(CThostFtdcRspInfoField* info, int requestId, bool) override {
            if (info != nullptr) {
                qf::log::error("ctp.session.response_error", {
                    {"message", "CTP response error"},
                    {"request_id", requestId},
                    {"error_id", info->ErrorID},
                    {"error_msg", info->ErrorMsg},
                });
            }
            const std::string error = info == nullptr ? "rsp error"
                : std::to_string(info->ErrorID) + ":" + info->ErrorMsg;
            owner_.failPendingQuery(requestId, error);
        }

        bool fillMeta(OrderReport& report) {
            std::lock_guard<std::mutex> lock(owner_.orderMetaMutex_);
            auto meta = owner_.orderMeta_.find(report.clientOrderId);
            if (meta == owner_.orderMeta_.end()) {
                return false;
            }
            return applyOrderMeta(&meta->second, report);
        }

        bool fillTradeMeta(TradeReport& report) {
            std::lock_guard<std::mutex> lock(owner_.orderMetaMutex_);
            auto meta = owner_.orderMeta_.find(report.clientOrderId);
            if (meta == owner_.orderMeta_.end()) {
                return false;
            }
            return applyOrderMeta(&meta->second, report);
        }

        static void warnUnknownMeta(const char* kind, std::uint64_t clientOrderId) {
            qf::log::warn("ctp.order.unknown_meta", {
                {"message", "unknown order metadata"},
                {"kind", kind == nullptr ? "" : kind},
                {"client_order_id", clientOrderId},
            });
        }

        void OnRspOrderInsert(CThostFtdcInputOrderField* input, CThostFtdcRspInfoField* info,
                              int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.order.insert_rejected", {
                    {"message", "order insert rejected"},
                    {"client_order_id", input == nullptr ? 0ULL : std::strtoull(input->OrderRef, nullptr, 10)},
                    {"instrument_id", input == nullptr ? "" : input->InstrumentID},
                    {"error_id", info->ErrorID},
                    {"error_msg", info->ErrorMsg},
                });
                if (owner_.orderHandler_ && input != nullptr) {
                    OrderReport report;
                    report.clientOrderId = std::strtoull(input->OrderRef, nullptr, 10);
                    report.instrumentId = input->InstrumentID;
                    report.status = "REJECTED";
                    report.reason = std::to_string(info->ErrorID) + ":" + info->ErrorMsg;
                    if (!fillMeta(report)) warnUnknownMeta("rsp_order_insert", report.clientOrderId);
                    owner_.orderHandler_(report);
                }
            }
        }

        /**
         * Exchange-side asynchronous reject. OnRspOrderInsert only covers
         * immediate local rejects; without this callback an exchange reject
         * leaves the order stuck in NEW/OPEN until reconciliation.
         */
        void OnErrRtnOrderInsert(CThostFtdcInputOrderField* input,
                                 CThostFtdcRspInfoField* info) override {
            if (input == nullptr) return;
            qf::log::error("ctp.order.insert_rejected_async", {
                {"message", "order insert rejected asynchronously"},
                {"client_order_id", std::strtoull(input->OrderRef, nullptr, 10)},
                {"instrument_id", input->InstrumentID},
                {"error_id", info == nullptr ? -1 : info->ErrorID},
                {"error_msg", info == nullptr ? "" : info->ErrorMsg},
            });
            if (!owner_.orderHandler_) return;
            OrderReport report;
            report.clientOrderId = std::strtoull(input->OrderRef, nullptr, 10);
            if (report.clientOrderId == 0) return;
            report.instrumentId = input->InstrumentID;
            report.status = "REJECTED";
            report.reason = info == nullptr ? "exchange rejected"
                : std::to_string(info->ErrorID) + ":" + info->ErrorMsg;
            if (!fillMeta(report)) warnUnknownMeta("err_rtn_order_insert", report.clientOrderId);
            owner_.orderHandler_(report);
        }

        void OnRspOrderAction(CThostFtdcInputOrderActionField* input, CThostFtdcRspInfoField* info,
                              int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.order.cancel_rejected", {
                    {"message", "order cancel rejected"},
                    {"error_id", info->ErrorID},
                    {"error_msg", info->ErrorMsg},
                });
                if (owner_.orderHandler_ && input != nullptr) {
                    OrderReport report;
                    report.clientOrderId = std::strtoull(input->OrderRef, nullptr, 10);
                    report.instrumentId = input->InstrumentID;
                    report.status = "CANCEL_FAILED";
                    report.reason = std::to_string(info->ErrorID) + ":" + info->ErrorMsg;
                    if (!fillMeta(report)) warnUnknownMeta("rsp_order_action", report.clientOrderId);
                    owner_.orderHandler_(report);
                }
            }
        }

        void OnRtnOrder(CThostFtdcOrderField* order) override {
            if (order == nullptr) {
                return;
            }
            if (owner_.orderHandler_) {
                OrderReport report;
                report.clientOrderId = std::strtoull(order->OrderRef, nullptr, 10);
                report.instrumentId = order->InstrumentID;
                report.orderSysId = order->OrderSysID;
                report.filledQty = order->VolumeTraded;
                report.remainingQty = remainingQtyFromVolumeTotal(order->VolumeTotal);
                report.avgPrice = order->LimitPrice;
                report.status = orderStatusToReportStatus(order->OrderStatus);
                if (!fillMeta(report)) warnUnknownMeta("rtn_order", report.clientOrderId);
                owner_.orderHandler_(report);
            }
        }

        void OnRtnTrade(CThostFtdcTradeField* trade) override {
            if (trade == nullptr) {
                return;
            }
            if (owner_.tradeHandler_) {
                TradeReport report;
                report.clientOrderId = std::strtoull(trade->OrderRef, nullptr, 10);
                report.instrumentId = trade->InstrumentID;
                report.tradeId = normalizeTradeId(owner_.config_.investorId,
                    trade->TradingDay, trade->TradeID);
                report.side = trade->Direction == THOST_FTDC_D_Buy ? Side::BUY : Side::SELL;
                report.price = trade->Price;
                report.qty = trade->Volume;
                report.timestampNanos = liveTradeNanos(trade->TradeTime);
                if (!fillTradeMeta(report)) warnUnknownMeta("rtn_trade", report.clientOrderId);
                owner_.tradeHandler_(report);
            }
        }

        void OnRspQryOrder(CThostFtdcOrderField* order, CThostFtdcRspInfoField* info,
                           int requestId, bool isLast) override {
            const bool hasError = info != nullptr && info->ErrorID != 0;
            const std::string errorText = hasError
                ? std::to_string(info->ErrorID) + ":" + info->ErrorMsg : "";
            if (hasError) {
                qf::log::error("ctp.query.order_failed", {
                    {"message", "order query failed"},
                    {"error", errorText},
                });
            }
            OrderSnapshot snapshot;
            bool hasSnapshot = false;
            if (!hasError && order != nullptr) {
                const std::uint64_t clientOrderId =
                    std::strtoull(order->OrderRef, nullptr, 10);
                {
                    std::lock_guard<std::mutex> metaLock(owner_.orderMetaMutex_);
                    auto& meta = owner_.orderMeta_[clientOrderId];
                    bool changed = false;
                    if (meta.instrumentId.empty()) {
                        meta.instrumentId = order->InstrumentID;
                        changed = true;
                    }
                    if (meta.exchangeId.empty()) {
                        meta.exchangeId = order->ExchangeID;
                        changed = true;
                    }
                    if (order->FrontID > 0 && meta.frontId != order->FrontID) {
                        meta.frontId = order->FrontID;
                        changed = true;
                    }
                    if (order->SessionID > 0 && meta.sessionId != order->SessionID) {
                        meta.sessionId = order->SessionID;
                        changed = true;
                    }
                    if (changed) {
                        owner_.orderMetaDirty_.store(true, std::memory_order_relaxed);
                    }
                }
                snapshot.clientOrderId = clientOrderId;
                snapshot.instrumentId = order->InstrumentID;
                snapshot.exchangeId = order->ExchangeID;
                snapshot.orderSysId = order->OrderSysID;
                snapshot.status = orderStatusToReportStatus(order->OrderStatus);
                snapshot.price = order->LimitPrice;
                snapshot.qty = originalQtyFromVolumeTotalOriginal(order->VolumeTotalOriginal);
                snapshot.filledQty = order->VolumeTraded;
                snapshot.remainingQty = remainingQtyFromVolumeTotal(order->VolumeTotal);
                snapshot.tradingDay = order->TradingDay;
                hasSnapshot = true;
            }
            PendingQuery completed;
            bool deliver = false;
            bool legacy = false;
            {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                const bool wasAsync = owner_.wasAsyncRequestLocked(requestId);
                auto it = owner_.pendingQueries_.find(requestId);
                if (it != owner_.pendingQueries_.end()
                    && it->second.kind == PendingKind::ORDERS) {
                    if (hasError) {
                        completed = std::move(it->second);
                        completed.failed = true;
                        completed.error = errorText;
                        owner_.pendingQueries_.erase(it);
                        deliver = true;
                    } else {
                        if (hasSnapshot) it->second.orders.push_back(std::move(snapshot));
                        if (isLast) {
                            completed = std::move(it->second);
                            owner_.pendingQueries_.erase(it);
                            deliver = true;
                        }
                    }
                } else if (wasAsync) {
                    qf::log::warn("ctp.query.order_late_response", {
                        {"message", "late or duplicate order query response"},
                        {"request_id", requestId},
                    });
                } else {
                    legacy = true;
                    if (!hasError && hasSnapshot) {
                        owner_.orders_.push_back(std::move(snapshot));
                    }
                    if (isLast) {
                        owner_.ordersReady_ = true;
                    }
                }
            }
            if (deliver) owner_.deliverPending(std::move(completed));
            if (legacy && isLast) {
                owner_.cv_.notify_all();
                std::size_t recovered = 0;
                {
                    std::lock_guard<std::mutex> metaLock(owner_.orderMetaMutex_);
                    recovered = owner_.orderMeta_.size();
                }
                qf::log::info("ctp.query.order_meta_recovered", {
                    {"message", "order metadata recovered"},
                    {"count", recovered},
                });
            }
        }

        void OnRspQryTrade(CThostFtdcTradeField* trade, CThostFtdcRspInfoField* info,
                           int requestId, bool isLast) override {
            const bool hasError = info != nullptr && info->ErrorID != 0;
            const std::string errorText = hasError
                ? std::to_string(info->ErrorID) + ":" + info->ErrorMsg : "";
            if (hasError) {
                qf::log::error("ctp.query.trade_failed", {
                    {"message", "trade query failed"},
                    {"error", errorText},
                });
            }
            TradeSnapshot snapshot;
            bool hasSnapshot = false;
            if (!hasError && trade != nullptr) {
                snapshot.clientOrderId = std::strtoull(trade->OrderRef, nullptr, 10);
                snapshot.tradeId = normalizeTradeId(owner_.config_.investorId,
                    trade->TradingDay, trade->TradeID);
                snapshot.instrumentId = trade->InstrumentID;
                snapshot.exchangeId = trade->ExchangeID;
                snapshot.side = trade->Direction == THOST_FTDC_D_Buy ? Side::BUY : Side::SELL;
                snapshot.price = trade->Price;
                snapshot.qty = trade->Volume;
                snapshot.tradingDay = trade->TradingDay;
                hasSnapshot = true;
            }
            PendingQuery completed;
            bool deliver = false;
            bool legacyIsLast = false;
            {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                const bool wasAsync = owner_.wasAsyncRequestLocked(requestId);
                auto it = owner_.pendingQueries_.find(requestId);
                if (it != owner_.pendingQueries_.end()
                    && it->second.kind == PendingKind::TRADES) {
                    if (hasError) {
                        completed = std::move(it->second);
                        completed.failed = true;
                        completed.error = errorText;
                        owner_.pendingQueries_.erase(it);
                        deliver = true;
                    } else {
                        if (hasSnapshot) it->second.trades.push_back(std::move(snapshot));
                        if (isLast) {
                            completed = std::move(it->second);
                            owner_.pendingQueries_.erase(it);
                            deliver = true;
                        }
                    }
                } else if (wasAsync) {
                    qf::log::warn("ctp.query.trade_late_response", {
                        {"message", "late or duplicate trade query response"},
                        {"request_id", requestId},
                    });
                } else {
                    if (!hasError && hasSnapshot) {
                        owner_.trades_.push_back(std::move(snapshot));
                    }
                    if (isLast) {
                        owner_.tradesReady_ = true;
                        legacyIsLast = true;
                    }
                }
            }
            if (deliver) owner_.deliverPending(std::move(completed));
            if (legacyIsLast) owner_.cv_.notify_all();
        }

        void OnRspQryTradingAccount(CThostFtdcTradingAccountField* account,
                                    CThostFtdcRspInfoField* info, int requestId,
                                    bool isLast) override {
            const bool hasError = info != nullptr && info->ErrorID != 0;
            const std::string errorText = hasError
                ? std::to_string(info->ErrorID) + ":" + info->ErrorMsg : "";
            if (hasError) {
                qf::log::error("ctp.query.account_failed", {
                    {"message", "account query failed"},
                    {"error", errorText},
                });
            }
            AccountSnapshot snapshot;
            bool hasSnapshot = false;
            if (!hasError && account != nullptr) {
                snapshot = AccountSnapshot{
                    owner_.config_.investorId,
                    account->Balance,
                    account->Available,
                    account->CurrMargin,
                    account->Commission,
                    account->Deposit,
                    account->Withdraw};
                hasSnapshot = true;
            }
            PendingQuery completed;
            bool deliver = false;
            {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                const bool wasAsync = owner_.wasAsyncRequestLocked(requestId);
                auto it = owner_.pendingQueries_.find(requestId);
                if (it != owner_.pendingQueries_.end()
                    && it->second.kind == PendingKind::ACCOUNT) {
                    if (hasError) {
                        completed = std::move(it->second);
                        completed.failed = true;
                        completed.error = errorText;
                        owner_.pendingQueries_.erase(it);
                        deliver = true;
                    } else {
                        if (hasSnapshot) it->second.account = snapshot;
                        if (isLast) {
                            completed = std::move(it->second);
                            owner_.pendingQueries_.erase(it);
                            deliver = true;
                        }
                    }
                } else if (wasAsync) {
                    qf::log::warn("ctp.query.account_late_response", {
                        {"message", "late or duplicate account query response"},
                        {"request_id", requestId},
                    });
                } else if (hasSnapshot) {
                    owner_.account_ = snapshot;
                    owner_.accountReady_ = true;
                }
            }
            if (deliver) owner_.deliverPending(std::move(completed));
            if (isLast) owner_.cv_.notify_all();
        }

        void OnRspQryDepthMarketData(CThostFtdcDepthMarketDataField* tick,
                                     CThostFtdcRspInfoField* info, int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.query.depth_failed", {
                    {"message", "depth market data query failed"},
                    {"error_id", info->ErrorID},
                    {"error_msg", info->ErrorMsg},
                });
                return;
            }
            owner_.emitDepthTick(tick, false);
        }

        void OnRspQryInstrumentCommissionRate(CThostFtdcInstrumentCommissionRateField* rate,
                                              CThostFtdcRspInfoField* info, int, bool isLast) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.query.commission_response_failed", {
                    {"message", "commission query failed"},
                    {"error_id", info->ErrorID},
                    {"error_msg", info->ErrorMsg},
                });
            } else if (rate != nullptr) {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                owner_.feeRates_.push_back(FeeRateSnapshot{
                    rate->InstrumentID, rate->ExchangeID,
                    rate->OpenRatioByMoney, rate->OpenRatioByVolume,
                    rate->CloseRatioByMoney, rate->CloseRatioByVolume,
                    rate->CloseTodayRatioByMoney, rate->CloseTodayRatioByVolume});
            }
            if (isLast) {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                owner_.feeReady_ = true;
                owner_.cv_.notify_all();
            }
        }

        void OnRspQryInstrumentMarginRate(CThostFtdcInstrumentMarginRateField* rate,
                                          CThostFtdcRspInfoField* info, int, bool isLast) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.query.margin_response_failed", {
                    {"message", "margin query failed"},
                    {"error_id", info->ErrorID},
                    {"error_msg", info->ErrorMsg},
                });
            } else if (rate != nullptr) {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                owner_.marginRates_.push_back(MarginRateSnapshot{
                    rate->InstrumentID, rate->ExchangeID,
                    std::string(1, rate->HedgeFlag),
                    rate->LongMarginRatioByMoney, rate->LongMarginRatioByVolume,
                    rate->ShortMarginRatioByMoney, rate->ShortMarginRatioByVolume,
                    rate->IsRelative != 0});
            }
            if (isLast) {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                owner_.marginReady_ = true;
                owner_.cv_.notify_all();
            }
        }

        void OnRspQryInvestorPosition(CThostFtdcInvestorPositionField* position,
                                      CThostFtdcRspInfoField* info, int requestId,
                                      bool isLast) override {
            const bool hasError = info != nullptr && info->ErrorID != 0;
            const std::string errorText = hasError
                ? std::to_string(info->ErrorID) + ":" + info->ErrorMsg : "";
            if (hasError) {
                qf::log::error("ctp.query.position_failed", {
                    {"message", "position query failed"},
                    {"error", errorText},
                });
            }
            PositionSnapshot snapshot;
            bool hasSnapshot = false;
            if (!hasError && position != nullptr && position->Position > 0) {
                snapshot.instrumentId = position->InstrumentID;
                snapshot.longQty = position->PosiDirection == THOST_FTDC_PD_Long
                    ? position->Position : 0;
                snapshot.shortQty = position->PosiDirection == THOST_FTDC_PD_Short
                    ? position->Position : 0;
                double multiplier = 1.0;
                auto found = owner_.multipliers_.find(position->InstrumentID);
                if (found != owner_.multipliers_.end()) multiplier = found->second;
                snapshot.avgPrice = position->PositionCost
                    / (std::max(position->Position, 1) * multiplier);
                if (position->PosiDirection == THOST_FTDC_PD_Long) {
                    snapshot.longAvgPrice = snapshot.avgPrice;
                } else {
                    snapshot.shortAvgPrice = snapshot.avgPrice;
                }
                snapshot.todayLong = position->PosiDirection == THOST_FTDC_PD_Long
                    ? position->TodayPosition : 0;
                snapshot.todayShort = position->PosiDirection == THOST_FTDC_PD_Short
                    ? position->TodayPosition : 0;
                snapshot.yesterdayLong = position->PosiDirection == THOST_FTDC_PD_Long
                    ? position->YdPosition : 0;
                snapshot.yesterdayShort = position->PosiDirection == THOST_FTDC_PD_Short
                    ? position->YdPosition : 0;
                snapshot.settlementPrice = position->SettlementPrice;
                hasSnapshot = true;
            }
            PendingQuery completed;
            bool deliver = false;
            bool legacyIsLast = false;
            {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                const bool wasAsync = owner_.wasAsyncRequestLocked(requestId);
                auto it = owner_.pendingQueries_.find(requestId);
                if (it != owner_.pendingQueries_.end()
                    && it->second.kind == PendingKind::POSITIONS) {
                    if (hasError) {
                        completed = std::move(it->second);
                        completed.failed = true;
                        completed.error = errorText;
                        owner_.pendingQueries_.erase(it);
                        deliver = true;
                    } else {
                        if (hasSnapshot) it->second.positions.push_back(std::move(snapshot));
                        if (isLast) {
                            completed = std::move(it->second);
                            owner_.pendingQueries_.erase(it);
                            deliver = true;
                        }
                    }
                } else if (wasAsync) {
                    qf::log::warn("ctp.query.position_late_response", {
                        {"message", "late or duplicate position query response"},
                        {"request_id", requestId},
                    });
                } else {
                    if (!hasError && hasSnapshot) {
                        owner_.positions_.push_back(std::move(snapshot));
                    }
                    if (isLast) {
                        owner_.positionsReady_ = true;
                        legacyIsLast = true;
                    }
                }
            }
            if (deliver) owner_.deliverPending(std::move(completed));
            if (legacyIsLast) owner_.cv_.notify_all();
        }

    private:
        CtpLiveSession& owner_;
    };

    class MdSpi final : public CThostFtdcMdSpi {
    public:
        explicit MdSpi(CtpLiveSession& owner) : owner_(owner) {
        }

        void OnFrontConnected() override {
            qf::log::info("ctp.session.md_front_connected", {{"message", "CTP MD front connected"}});
            CThostFtdcReqUserLoginField field;
            std::memset(&field, 0, sizeof(field));
            copy(field.BrokerID, owner_.config_.brokerId);
            copy(field.UserID, owner_.config_.investorId);
            copy(field.Password, owner_.config_.password);
            owner_.md_->ReqUserLogin(&field, owner_.nextRequestId());
        }

        void OnFrontDisconnected(int reason) override {
            qf::log::warn("ctp.session.md_front_disconnected", {
                {"message", "CTP MD front disconnected"},
                {"reason", reason},
            });
            owner_.mdReady_ = false;
            owner_.cv_.notify_all();
        }

        void OnHeartBeatWarning(int timeLapse) override {
            qf::log::warn("ctp.session.md_heartbeat_warning", {
                {"message", "MD heartbeat warning; re-subscribing"},
                {"seconds", timeLapse},
            });
            // Some CTP MD fronts drop the subscription table while the TCP
            // session remains connected. Re-issue the subscription on the
            // existing session; do not create a second login.
            subscribeAll();
        }

        void OnRspUserLogin(CThostFtdcRspUserLoginField*, CThostFtdcRspInfoField* info,
                            int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.session.md_login_failed", {
                    {"message", "CTP MD login failed"},
                    {"error_id", info->ErrorID},
                    {"error_msg", info->ErrorMsg},
                });
                owner_.cv_.notify_all();
                return;
            }
            subscribeAll();
            owner_.mdReady_ = true;
            owner_.cv_.notify_all();
        }

        void OnRspSubMarketData(CThostFtdcSpecificInstrumentField* instrument,
                                CThostFtdcRspInfoField* info, int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                qf::log::error("ctp.md.subscribe_failed", {
                    {"message", "market data subscribe failed"},
                    {"error_id", info->ErrorID},
                });
            } else if (instrument != nullptr) {
                qf::log::info("ctp.md.subscribed", {
                    {"message", "market data subscribed"},
                    {"instrument_id", instrument->InstrumentID},
                });
            }
        }

        void OnRtnDepthMarketData(CThostFtdcDepthMarketDataField* tick) override {
            // P0-07: no per-tick stdout; it is a synchronous write on the CTP
            // callback thread. Tick counters are exposed through telemetry.
            owner_.emitDepthTick(tick, true);
        }

    private:
        void subscribeAll() {
            if (owner_.md_ == nullptr) return;
            std::vector<char*> names;
            names.reserve(owner_.instruments_.size());
            for (auto& instrument : owner_.instruments_) {
                names.push_back(const_cast<char*>(instrument.c_str()));
            }
            if (!names.empty()) {
                owner_.md_->SubscribeMarketData(names.data(), static_cast<int>(names.size()));
            }
        }

        CtpLiveSession& owner_;
    };

    static void copy(char* destination, std::size_t size, const std::string& value) {
        std::snprintf(destination, size, "%s", value.c_str());
    }

    template <std::size_t N>
    static void copy(char (&destination)[N], const std::string& value) {
        copy(destination, N, value);
    }

    static std::string orderRef(std::uint64_t clientOrderId) {
        return std::to_string(clientOrderId % 1000000000000ULL);
    }

    int nextRequestId() {
        return ++requestId_;
    }

    qf::CtpConfig config_;
    std::atomic<SessionState> state_{SessionState::DOWN};
    CThostFtdcTraderApi* trader_{nullptr};
    CThostFtdcMdApi* md_{nullptr};
    TraderSpi* traderSpi_{nullptr};
    MdSpi* mdSpi_{nullptr};
    std::vector<std::string> instruments_;
    std::map<std::string, double> multipliers_;
    std::atomic<int> requestId_{0};
    int frontId_{0};
    int sessionId_{0};

public:
    std::uint64_t sourceSessionId() const override {
        if (frontId_ == 0 && sessionId_ == 0) return 1;
        return (static_cast<std::uint64_t>(static_cast<std::uint32_t>(frontId_)) << 32)
            | static_cast<std::uint32_t>(sessionId_);
    }

private:
    enum class PendingKind { ACCOUNT, POSITIONS, ORDERS, TRADES };
    struct PendingQuery {
        PendingKind kind{PendingKind::ACCOUNT};
        CtpSession::AccountQueryCallback accountCb;
        CtpSession::PositionsQueryCallback positionsCb;
        CtpSession::OrdersQueryCallback ordersCb;
        CtpSession::TradesQueryCallback tradesCb;
        AccountSnapshot account;
        std::vector<PositionSnapshot> positions;
        std::vector<OrderSnapshot> orders;
        std::vector<TradeSnapshot> trades;
        bool failed{false};
        std::string error;
    };

    bool hasPendingLocked(PendingKind kind) const {
        for (const auto& [id, pending] : pendingQueries_) {
            (void)id;
            if (pending.kind == kind) return true;
        }
        return false;
    }

    void rememberAsyncRequestLocked(int requestId) {
        asyncRequestIds_.insert(requestId);
        if (asyncRequestIds_.size() > 8192) {
            asyncRequestIds_.erase(asyncRequestIds_.begin());
        }
    }

    bool wasAsyncRequestLocked(int requestId) const {
        return asyncRequestIds_.count(requestId) != 0;
    }

    void deliverPending(PendingQuery pending) {
        const bool ok = !pending.failed;
        switch (pending.kind) {
            case PendingKind::ACCOUNT:
                if (pending.accountCb) {
                    pending.accountCb(ok, ok ? pending.account : AccountSnapshot{},
                                      pending.error);
                }
                break;
            case PendingKind::POSITIONS:
                if (pending.positionsCb) {
                    pending.positionsCb(ok, ok ? pending.positions
                                               : std::vector<PositionSnapshot>{},
                                        pending.error);
                }
                break;
            case PendingKind::ORDERS:
                if (pending.ordersCb) {
                    pending.ordersCb(ok, ok ? pending.orders
                                            : std::vector<OrderSnapshot>{},
                                     pending.error);
                }
                break;
            case PendingKind::TRADES:
                if (pending.tradesCb) {
                    pending.tradesCb(ok, ok ? pending.trades
                                            : std::vector<TradeSnapshot>{},
                                     pending.error);
                }
                break;
        }
    }

    bool failPendingQuery(int requestId, const std::string& error) {
        PendingQuery pending;
        bool found = false;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            auto it = pendingQueries_.find(requestId);
            if (it != pendingQueries_.end()) {
                pending = std::move(it->second);
                pending.failed = true;
                pending.error = error;
                pendingQueries_.erase(it);
                found = true;
            }
        }
        if (found) deliverPending(std::move(pending));
        return found;
    }

    std::map<int, PendingQuery> pendingQueries_;
    std::set<int> asyncRequestIds_;

    std::atomic<bool> mdReady_{false};
    std::chrono::steady_clock::time_point mdStartedAt_{};
    MarketDataSilenceTracker mdSilence_;

    static bool tradingTime() {
        std::time_t now = std::time(nullptr);
        std::tm local{};
        localtime_r(&now, &local);
        int minute = local.tm_hour * 60 + local.tm_min;
        return (minute >= 9 * 60 && minute <= 15 * 60)
            || minute >= 21 * 60 || minute <= 2 * 60 + 30;
    }
    bool accountReady_{false};
    bool positionsReady_{false};
    bool feeReady_{false};
    bool marginReady_{false};
    std::vector<FeeRateSnapshot> feeRates_;
    std::vector<MarginRateSnapshot> marginRates_;
    bool ordersReady_{false};
    bool tradesReady_{false};
    AccountSnapshot account_;
    std::vector<PositionSnapshot> positions_;
    std::vector<OrderSnapshot> orders_;
    std::vector<TradeSnapshot> trades_;
    ReportHandler orderHandler_;
    TickHandler tickHandler_;
    TradeHandler tradeHandler_;
    static constexpr const char* kOrderMetaFile = "./ctp_order_meta.tsv";

    void loadOrderMeta() {
        std::ifstream in(kOrderMetaFile);
        std::string line;
        while (std::getline(in, line)) {
            std::uint64_t id = 0;
            CtpOrderMeta meta;
            if (!parseOrderMetaLine(line, id, meta)) continue;
            orderMeta_[id] = std::move(meta);
        }
    }

    /** Called from the async file writer thread, never from the event loop. */
    void flushOrderMetaIfDirty() override {
        if (!orderMetaDirty_.exchange(false, std::memory_order_relaxed)) return;
        std::string content;
        {
            std::lock_guard<std::mutex> lock(orderMetaMutex_);
            for (const auto& [id, meta] : orderMeta_) {
                content += formatOrderMetaLine(id, meta);
            }
        }
        std::string error;
        if (!atomicWriteFile(kOrderMetaFile, content, &error)) {
            orderMetaDirty_.store(true, std::memory_order_relaxed);
            qf::log::error("ctp.order.meta_write_failed", {
                {"message", "order metadata write failed"},
                {"error", error},
            });
        }
    }

    std::map<std::uint64_t, CtpOrderMeta> orderMeta_;
    std::atomic<bool> orderMetaDirty_{false};
    mutable std::mutex orderMetaMutex_;
    mutable std::mutex mutex_;
    std::condition_variable cv_;
};

}  // namespace qf

#endif  // QF_WITH_CTP
