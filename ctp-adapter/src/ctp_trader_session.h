#pragma once

#ifdef QF_WITH_CTP

#include "ctp_config.h"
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
        if (mdReady_) {
            const auto now = std::chrono::steady_clock::now();
            // CTP MD fronts can keep the TCP session and subscription alive
            // while silently stopping OnRtnDepthMarketData. During trading
            // hours, rebuild the MD session if no tick arrived for 5s.
            if (tradingTime() && lastMdTickAt_ != std::chrono::steady_clock::time_point{}
                && now - lastMdTickAt_ > std::chrono::seconds(5)
                && now - lastMdRebuildAt_ > std::chrono::seconds(10)) {
                std::cerr << "[ctp] md tick silent for >5s; rebuilding MD session\n";
                lastMdRebuildAt_ = now;
                mdReady_ = false;
                startMarketData(false);
            }
            return true;
        }
        const auto now = std::chrono::steady_clock::now();
        if (md_ != nullptr && now - mdStartedAt_ < std::chrono::seconds(30)) {
            return true; // login/subscription still in flight
        }
        startMarketData(false);
        return md_ != nullptr;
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
        lastMdTickAt_ = mdStartedAt_;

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
        OrderMeta meta;
        meta.instrumentId = request.instrumentId;
        meta.exchangeId = request.exchangeId;
        meta.requestId = request.requestId;
        meta.strategyKey = request.strategyKey;
        meta.deploymentId = request.deploymentId;
        meta.deploymentGeneration = request.deploymentGeneration;
        meta.orderEpoch = request.orderEpoch;
        meta.routeId = request.routeId;
        meta.environment = request.environment;
        orderMeta_[request.clientOrderId] = meta;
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
        field.TimeCondition = THOST_FTDC_TC_GFD;
        field.VolumeCondition = THOST_FTDC_VC_AV;
        field.MinVolume = 1;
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
        auto cancelMeta = orderMeta_.find(clientOrderId);
        if (cancelMeta != orderMeta_.end()) {
            report.requestId = cancelMeta->second.requestId;
            report.strategyKey = cancelMeta->second.strategyKey;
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
        auto meta = orderMeta_.find(clientOrderId);
        if (meta != orderMeta_.end()) {
            copy(field.InstrumentID, meta->second.instrumentId);
            copy(field.ExchangeID, meta->second.exchangeId);
        }
        field.FrontID = meta != orderMeta_.end() && meta->second.frontId > 0
            ? meta->second.frontId : frontId_;
        field.SessionID = meta != orderMeta_.end() && meta->second.sessionId > 0
            ? meta->second.sessionId : sessionId_;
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

    void emitDepthTick(const CThostFtdcDepthMarketDataField* tick) {
        lastMdTickAt_ = std::chrono::steady_clock::now();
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
                std::cerr << "[ctp] commission request failed instrument=" << instrument
                          << " rc=" << rc << "\n";
                continue;
            }
            std::unique_lock<std::mutex> lock(mutex_);
            cv_.wait_for(lock, std::chrono::seconds(3), [this] { return feeReady_; });
            if (feeReady_) {
                result.insert(result.end(), feeRates_.begin(), feeRates_.end());
            } else {
                std::cerr << "[ctp] commission query timeout instrument=" << instrument << "\n";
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
                std::cerr << "[ctp] margin request failed instrument=" << instrument
                          << " rc=" << rc << "\n";
                continue;
            }
            std::unique_lock<std::mutex> lock(mutex_);
            cv_.wait_for(lock, std::chrono::seconds(3), [this] { return marginReady_; });
            if (marginReady_) {
                result.insert(result.end(), marginRates_.begin(), marginRates_.end());
            } else {
                std::cerr << "[ctp] margin query timeout instrument=" << instrument << "\n";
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
        switch (status) {
            case '0': return "FILLED";
            case '1': return "PARTIAL";
            case '2': return "PARTIAL";
            case '3': return "OPEN";
            case '4': return "CANCELED";
            case '5': return "CANCELED";
            default: return "NEW";
        }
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
            std::cerr << "[ctp] front disconnected reason=" << reason << "\n";
            owner_.state_ = SessionState::DOWN;
            owner_.cv_.notify_all();
        }

        void OnRspAuthenticate(CThostFtdcRspAuthenticateField*, CThostFtdcRspInfoField* info,
                               int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] authenticate failed: " << info->ErrorID << " " << info->ErrorMsg << "\n";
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
                std::cerr << "[ctp] login failed: " << info->ErrorID << " " << info->ErrorMsg << "\n";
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
                std::cerr << "[ctp] settlement confirm failed: " << info->ErrorID << "\n";
                owner_.state_ = SessionState::DOWN;
            } else {
                std::cout << "[ctp] login ready frontId=" << owner_.frontId_
                          << " sessionId=" << owner_.sessionId_ << "\n";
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
                std::cerr << "[ctp] rsp error request=" << requestId
                          << " id=" << info->ErrorID << " " << info->ErrorMsg << "\n";
            }
        }

        void fillMeta(OrderReport& report) {
            auto meta = owner_.orderMeta_.find(report.clientOrderId);
            if (meta != owner_.orderMeta_.end()) {
                report.requestId = meta->second.requestId;
                report.strategyKey = meta->second.strategyKey;
                report.deploymentId = meta->second.deploymentId;
                report.deploymentGeneration = meta->second.deploymentGeneration;
                report.orderEpoch = meta->second.orderEpoch;
                report.routeId = meta->second.routeId;
                report.environment = meta->second.environment;
            }
        }

        void OnRspOrderInsert(CThostFtdcInputOrderField* input, CThostFtdcRspInfoField* info,
                              int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] order insert rejected: " << info->ErrorID << " " << info->ErrorMsg << "\n";
                if (owner_.orderHandler_ && input != nullptr) {
                    OrderReport report;
                    report.clientOrderId = std::strtoull(input->OrderRef, nullptr, 10);
                    report.instrumentId = input->InstrumentID;
                    report.status = "REJECTED";
                    report.reason = std::to_string(info->ErrorID) + ":" + info->ErrorMsg;
                    fillMeta(report);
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
            std::cerr << "[ctp] order insert rejected asynchronously: "
                      << (info == nullptr ? -1 : info->ErrorID) << " "
                      << (info == nullptr ? "" : info->ErrorMsg) << "\n";
            if (!owner_.orderHandler_) return;
            OrderReport report;
            report.clientOrderId = std::strtoull(input->OrderRef, nullptr, 10);
            if (report.clientOrderId == 0) return;
            report.instrumentId = input->InstrumentID;
            report.status = "REJECTED";
            report.reason = info == nullptr ? "exchange rejected"
                : std::to_string(info->ErrorID) + ":" + info->ErrorMsg;
            fillMeta(report);
            owner_.orderHandler_(report);
        }

        void OnRspOrderAction(CThostFtdcInputOrderActionField* input, CThostFtdcRspInfoField* info,
                              int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] cancel rejected: " << info->ErrorID << " " << info->ErrorMsg << "\n";
                if (owner_.orderHandler_ && input != nullptr) {
                    OrderReport report;
                    report.clientOrderId = std::strtoull(input->OrderRef, nullptr, 10);
                    report.instrumentId = input->InstrumentID;
                    report.status = "CANCEL_FAILED";
                    report.reason = std::to_string(info->ErrorID) + ":" + info->ErrorMsg;
                    fillMeta(report);
                    owner_.orderHandler_(report);
                }
            }
        }

        void OnRtnOrder(CThostFtdcOrderField* order) override {
            if (order == nullptr) {
                return;
            }
            std::cout << "[ctp] order update ref=" << order->OrderRef
                      << " status=" << order->OrderStatus
                      << " traded=" << order->VolumeTraded
                      << "/" << order->VolumeTotal
                      << " sys=" << order->OrderSysID << "\n";
            if (owner_.orderHandler_) {
                OrderReport report;
                report.clientOrderId = std::strtoull(order->OrderRef, nullptr, 10);
                report.instrumentId = order->InstrumentID;
                report.orderSysId = order->OrderSysID;
                report.filledQty = order->VolumeTraded;
                report.remainingQty = std::max(0, order->VolumeTotal - order->VolumeTraded);
                report.avgPrice = order->LimitPrice;
                fillMeta(report);
                switch (order->OrderStatus) {
                    case '0': report.status = "FILLED"; break;
                    case '1': report.status = "PARTIAL"; break;
                    case '2': report.status = "PARTIAL"; break;
                    case '3': report.status = "OPEN"; break;
                    case '4': report.status = "CANCELED"; break;
                    case '5': report.status = "CANCELED"; break;
                    default: report.status = "NEW"; break;
                }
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
                report.tradeId = trade->TradeID;
                report.side = trade->Direction == THOST_FTDC_D_Buy ? Side::BUY : Side::SELL;
                report.price = trade->Price;
                report.qty = trade->Volume;
                report.timestampNanos = liveTradeNanos(trade->TradeTime);
                auto meta = owner_.orderMeta_.find(report.clientOrderId);
                if (meta != owner_.orderMeta_.end()) {
                    report.requestId = meta->second.requestId;
                    report.strategyKey = meta->second.strategyKey;
                    report.deploymentId = meta->second.deploymentId;
                    report.deploymentGeneration = meta->second.deploymentGeneration;
                    report.orderEpoch = meta->second.orderEpoch;
                    report.routeId = meta->second.routeId;
                    report.environment = meta->second.environment;
                }
                owner_.tradeHandler_(report);
            }
        }

        void OnRspQryOrder(CThostFtdcOrderField* order, CThostFtdcRspInfoField* info,
                           int, bool isLast) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] order query failed: " << info->ErrorID << " "
                          << info->ErrorMsg << "\n";
            } else if (order != nullptr) {
                const std::uint64_t clientOrderId =
                    std::strtoull(order->OrderRef, nullptr, 10);
                auto& meta = owner_.orderMeta_[clientOrderId];
                if (meta.instrumentId.empty()) meta.instrumentId = order->InstrumentID;
                if (meta.exchangeId.empty()) meta.exchangeId = order->ExchangeID;
                if (order->FrontID > 0) meta.frontId = order->FrontID;
                if (order->SessionID > 0) meta.sessionId = order->SessionID;
                OrderSnapshot snapshot;
                snapshot.clientOrderId = clientOrderId;
                snapshot.instrumentId = order->InstrumentID;
                snapshot.exchangeId = order->ExchangeID;
                snapshot.orderSysId = order->OrderSysID;
                snapshot.status = orderStatusText(order->OrderStatus);
                snapshot.price = order->LimitPrice;
                snapshot.qty = order->VolumeTotal;
                snapshot.filledQty = order->VolumeTraded;
                snapshot.remainingQty = std::max(0, order->VolumeTotal - order->VolumeTraded);
                snapshot.tradingDay = order->TradingDay;
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                owner_.orders_.push_back(std::move(snapshot));
                // requestId/strategyKey remain from the persisted file when
                // present. The control plane can also attribute by
                // clientOrderId for orders that predate this adapter process.
            }
            if (isLast) {
                owner_.saveOrderMeta();
                {
                    std::lock_guard<std::mutex> lock(owner_.mutex_);
                    owner_.ordersReady_ = true;
                }
                owner_.cv_.notify_all();
                std::cout << "[ctp] order meta recovered count="
                          << owner_.orderMeta_.size() << "\n";
            }
        }

        void OnRspQryTrade(CThostFtdcTradeField* trade, CThostFtdcRspInfoField* info,
                           int, bool isLast) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] trade query failed: " << info->ErrorID << " "
                          << info->ErrorMsg << "\n";
            } else if (trade != nullptr) {
                TradeSnapshot snapshot;
                snapshot.clientOrderId = std::strtoull(trade->OrderRef, nullptr, 10);
                snapshot.tradeId = trade->TradeID;
                snapshot.instrumentId = trade->InstrumentID;
                snapshot.exchangeId = trade->ExchangeID;
                snapshot.side = trade->Direction == THOST_FTDC_D_Buy ? Side::BUY : Side::SELL;
                snapshot.price = trade->Price;
                snapshot.qty = trade->Volume;
                snapshot.tradingDay = trade->TradingDay;
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                owner_.trades_.push_back(std::move(snapshot));
            }
            if (isLast) {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                owner_.tradesReady_ = true;
                owner_.cv_.notify_all();
            }
        }

        void OnRspQryTradingAccount(CThostFtdcTradingAccountField* account,
                                    CThostFtdcRspInfoField* info, int, bool isLast) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] account query failed: " << info->ErrorID << "\n";
            } else if (account != nullptr) {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                owner_.account_ = AccountSnapshot{
                    owner_.config_.investorId,
                    account->Balance,
                    account->Available,
                    account->CurrMargin,
                    account->Commission,
                    account->Deposit,
                    account->Withdraw
                };
                owner_.accountReady_ = true;
            }
            if (isLast) {
                owner_.cv_.notify_all();
            }
        }

        void OnRspQryDepthMarketData(CThostFtdcDepthMarketDataField* tick,
                                     CThostFtdcRspInfoField* info, int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] depth query failed: " << info->ErrorID
                          << " " << info->ErrorMsg << "\n";
                return;
            }
            owner_.emitDepthTick(tick);
        }

        void OnRspQryInstrumentCommissionRate(CThostFtdcInstrumentCommissionRateField* rate,
                                              CThostFtdcRspInfoField* info, int, bool isLast) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] commission query failed: " << info->ErrorID
                          << " " << info->ErrorMsg << "\n";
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
                std::cerr << "[ctp] margin query failed: " << info->ErrorID
                          << " " << info->ErrorMsg << "\n";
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
                                      CThostFtdcRspInfoField* info, int, bool isLast) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] position query failed: " << info->ErrorID << "\n";
            } else if (position != nullptr && position->Position > 0) {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                PositionSnapshot snapshot;
                snapshot.instrumentId = position->InstrumentID;
                snapshot.longQty = position->PosiDirection == THOST_FTDC_PD_Long ? position->Position : 0;
                snapshot.shortQty = position->PosiDirection == THOST_FTDC_PD_Short ? position->Position : 0;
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
                snapshot.todayLong = position->PosiDirection == THOST_FTDC_PD_Long ? position->TodayPosition : 0;
                snapshot.todayShort = position->PosiDirection == THOST_FTDC_PD_Short ? position->TodayPosition : 0;
                snapshot.yesterdayLong = position->PosiDirection == THOST_FTDC_PD_Long ? position->YdPosition : 0;
                snapshot.yesterdayShort = position->PosiDirection == THOST_FTDC_PD_Short ? position->YdPosition : 0;
                snapshot.settlementPrice = position->SettlementPrice;
                owner_.positions_.push_back(snapshot);
            }
            if (isLast) {
                std::lock_guard<std::mutex> lock(owner_.mutex_);
                owner_.positionsReady_ = true;
                owner_.cv_.notify_all();
            }
        }

    private:
        CtpLiveSession& owner_;
    };

    class MdSpi final : public CThostFtdcMdSpi {
    public:
        explicit MdSpi(CtpLiveSession& owner) : owner_(owner) {
        }

        void OnFrontConnected() override {
            std::cerr << "[ctp] md front connected\n";
            CThostFtdcReqUserLoginField field;
            std::memset(&field, 0, sizeof(field));
            copy(field.BrokerID, owner_.config_.brokerId);
            copy(field.UserID, owner_.config_.investorId);
            copy(field.Password, owner_.config_.password);
            owner_.md_->ReqUserLogin(&field, owner_.nextRequestId());
        }

        void OnFrontDisconnected(int reason) override {
            std::cerr << "[ctp] md front disconnected reason=" << reason << "\n";
            owner_.mdReady_ = false;
            owner_.cv_.notify_all();
        }

        void OnHeartBeatWarning(int timeLapse) override {
            std::cerr << "[ctp] md heartbeat warning " << timeLapse << "s; re-subscribing\n";
            // Some CTP MD fronts drop the subscription table while the TCP
            // session remains connected. Re-issue the subscription on the
            // existing session; do not create a second login.
            subscribeAll();
        }

        void OnRspUserLogin(CThostFtdcRspUserLoginField*, CThostFtdcRspInfoField* info,
                            int, bool) override {
            if (info != nullptr && info->ErrorID != 0) {
                std::cerr << "[ctp] md login failed: " << info->ErrorID << " " << info->ErrorMsg << "\n";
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
                std::cerr << "[ctp] subscribe failed: " << info->ErrorID << "\n";
            } else if (instrument != nullptr) {
                std::cout << "[ctp] subscribed " << instrument->InstrumentID << "\n";
            }
        }

        void OnRtnDepthMarketData(CThostFtdcDepthMarketDataField* tick) override {
            // P0-07: no per-tick stdout; it is a synchronous write on the CTP
            // callback thread. Tick counters are exposed through telemetry.
            owner_.emitDepthTick(tick);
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
    std::atomic<bool> mdReady_{false};
    std::chrono::steady_clock::time_point mdStartedAt_{};
    std::chrono::steady_clock::time_point lastMdTickAt_{};
    std::chrono::steady_clock::time_point lastMdRebuildAt_{};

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
    struct OrderMeta {
        std::string instrumentId;
        std::string exchangeId;
        std::string requestId;
        std::string strategyKey;
        int frontId{0};
        int sessionId{0};
        // P0-05: echoed on every order update / trade.
        std::uint64_t deploymentId{0};
        std::uint64_t deploymentGeneration{0};
        std::uint64_t orderEpoch{0};
        std::string routeId;
        std::string environment{"SHADOW"};
    };
    static constexpr const char* kOrderMetaFile = "./ctp_order_meta.tsv";

    void loadOrderMeta() {
        std::ifstream in(kOrderMetaFile);
        std::string line;
        while (std::getline(in, line)) {
            std::istringstream row(line);
            std::uint64_t id = 0;
            OrderMeta meta;
            if (!(row >> id >> meta.instrumentId >> meta.exchangeId
                  >> meta.requestId >> meta.strategyKey)) {
                continue;
            }
            // Older files do not contain FrontID/SessionID. Reading them is
            // optional; the next ReqQryOrder fills them in.
            row >> meta.frontId >> meta.sessionId;
            // Older files end here; the deployment context then stays at 0.
            row >> meta.deploymentId >> meta.deploymentGeneration >> meta.orderEpoch
                >> meta.routeId >> meta.environment;
            orderMeta_[id] = std::move(meta);
        }
    }

    /** P0-07: order metadata is flushed from the poll loop, not the callback. */
    void flushOrderMetaIfDirty() override {
        if (!orderMetaDirty_.exchange(false, std::memory_order_relaxed)) return;
        saveOrderMeta();
    }

    void saveOrderMeta() const {
        const std::string tmp = std::string(kOrderMetaFile) + ".tmp";
        std::ofstream out(tmp, std::ios::trunc);
        if (!out) return;
        for (const auto& [id, meta] : orderMeta_) {
            out << id << ' ' << meta.instrumentId << ' ' << meta.exchangeId << ' '
                << meta.requestId << ' ' << meta.strategyKey << ' '
                << meta.frontId << ' ' << meta.sessionId << ' '
                << meta.deploymentId << ' ' << meta.deploymentGeneration << ' '
                << meta.orderEpoch << ' ' << meta.routeId << ' '
                << meta.environment << '\n';
        }
        out.flush();
        if (out.good()) {
            std::rename(tmp.c_str(), kOrderMetaFile);
        }
    }

    std::map<std::uint64_t, OrderMeta> orderMeta_;
    std::atomic<bool> orderMetaDirty_{false};
    mutable std::mutex mutex_;
    std::condition_variable cv_;
};

}  // namespace qf

#endif  // QF_WITH_CTP
