#pragma once

#include "ctp_session.h"

#include <Aeron.h>
#include <concurrent/BusySpinIdleStrategy.h>

#include <algorithm>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <iostream>
#include <atomic>
#include <memory>
#include <stdexcept>
#include <string>
#include <thread>

#include "quantlink_fin_sbe/AccountSnapshot.h"
#include "quantlink_fin_sbe/CancelRequestV2.h"
#include "quantlink_fin_sbe/CtpOrderSnapshot.h"
#include "quantlink_fin_sbe/CtpTradeSnapshot.h"
#include "quantlink_fin_sbe/MarketData.h"
#include "quantlink_fin_sbe/MessageHeader.h"
#include "quantlink_fin_sbe/OrderRequest.h"
#include "quantlink_fin_sbe/OrderRequestV2.h"
#include "quantlink_fin_sbe/OrderUpdateV2.h"
#include "quantlink_fin_sbe/PositionSnapshotV2.h"
#include "quantlink_fin_sbe/TradeV2.h"

namespace qf {

static inline std::uint64_t epochNanos() {
    return static_cast<std::uint64_t>(
        std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::system_clock::now().time_since_epoch()).count());
}

/**
 * CTP Adapter <-> Aeron/SBE bridge. The adapter owns the CTP session; this
 * class only moves ticks/reports/orders across the Aeron boundary.
 */
class CtpAeronBridge {
public:
    CtpAeronBridge(const std::string& dir, CtpSession& session,
                   int mdStream = 1001, int orderStream = 2001,
                   int updateStream = 2002, int tradeStream = 2003,
                   int cancelStream = 2004, std::string agentId = "",
                   std::string boundAccount = "", long expectedFencingToken = 0,
                   int positionStream = 2006, int accountStream = 2007,
                   int orderSnapshotStream = 2008, int tradeSnapshotStream = 2009)
        : session_(session), agentId_(std::move(agentId)),
          boundAccount_(std::move(boundAccount)),
          expectedFencingToken_(expectedFencingToken) {
        loadOrderSequence();
        aeron::Context context;
        context.aeronDir(dir);
        context.preTouchMappedMemory(true);
        aeron_ = aeron::Aeron::connect(context);
        mdPub_ = findPublication(aeron_->addPublication("aeron:ipc", mdStream));
        updatePub_ = findPublication(aeron_->addPublication("aeron:ipc", updateStream));
        tradePub_ = findPublication(aeron_->addPublication("aeron:ipc", tradeStream));
        orderSub_ = findSubscription(aeron_->addSubscription("aeron:ipc", orderStream));
        cancelSub_ = findSubscription(aeron_->addSubscription("aeron:ipc", cancelStream));
        positionPub_ = findPublication(aeron_->addPublication("aeron:ipc", positionStream));
        accountPub_ = findPublication(aeron_->addPublication("aeron:ipc", accountStream));
        orderSnapshotPub_ = findPublication(
            aeron_->addPublication("aeron:ipc", orderSnapshotStream));
        tradeSnapshotPub_ = findPublication(
            aeron_->addPublication("aeron:ipc", tradeSnapshotStream));

        session_.setTickHandler([this](const Tick& tick) { publishTick(tick); });
        session_.setReportHandler([this](const OrderReport& report) { publishOrder(report); });
        session_.setTradeHandler([this](const TradeReport& trade) { publishTrade(trade); });
        std::cout << "[ctp-aeron] connected dir=" << dir << std::endl;
    }

    void publishPositions(const std::string& accountId, const std::vector<PositionSnapshot>& positions) {
        for (const auto& position : positions) {
            alignas(64) char storage[2048];
            std::memset(storage, 0, sizeof(storage));
            aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
            quantlink_fin_sbe::PositionSnapshotV2 message;
            message.wrapAndApplyHeader(storage, 0, sizeof(storage))
                .putAccountId(accountId)
                .putInstrumentId(position.instrumentId)
                .longQty(position.longQty)
                .shortQty(position.shortQty)
                .todayLong(position.todayLong)
                .todayShort(position.todayShort)
                .yesterdayLong(position.yesterdayLong)
                .yesterdayShort(position.yesterdayShort)
                .avgPrice(position.avgPrice)
                .timestamp(epochNanos())
                .longAvgPrice(position.longAvgPrice)
                .shortAvgPrice(position.shortAvgPrice)
                .deploymentId(0)
                .deploymentGeneration(0)
                .orderEpoch(0)
                .fencingToken(expectedFencingToken_);
            offer(*positionPub_, buffer, message.encodedLength() + 8);
        }
        // Sentinel: empty instrumentId = end of this account snapshot.
        alignas(64) char storage[512];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        quantlink_fin_sbe::PositionSnapshotV2 end;
        end.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putAccountId(accountId)
            .putInstrumentId("")
            .timestamp(epochNanos())
            .deploymentId(0)
            .deploymentGeneration(0)
            .orderEpoch(0)
            .fencingToken(expectedFencingToken_);
        offer(*positionPub_, buffer, end.encodedLength() + 8);
    }

    void publishAccount(const std::string& accountId, const AccountSnapshot& account) {
        alignas(64) char storage[1024];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        quantlink_fin_sbe::AccountSnapshot message;
        message.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putAccountId(accountId)
            .balance(account.balance)
            .available(account.available)
            .margin(account.margin)
            .frozenMargin(0)
            .commission(account.commission)
            .closeProfit(0)
            .positionProfit(0)
            .timestamp(epochNanos())
            .deposit(account.deposit)
            .withdraw(account.withdraw);
        offer(*accountPub_, buffer, message.encodedLength() + 8);
    }

    void publishOrderSnapshot(const std::string& accountId,
                              const std::vector<OrderSnapshot>& orders,
                              std::uint64_t timestamp) {
        for (const auto& order : orders) {
            alignas(64) char storage[2048];
            std::memset(storage, 0, sizeof(storage));
            aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
            quantlink_fin_sbe::CtpOrderSnapshot message;
            message.wrapAndApplyHeader(storage, 0, sizeof(storage))
                .putAccountId(accountId)
                .clientOrderId(order.clientOrderId)
                .putInstrumentId(order.instrumentId)
                .putExchangeId(order.exchangeId)
                .putOrderSysId(order.orderSysId)
                .status(status(order.status))
                .price(order.price)
                .qty(order.qty)
                .filledQty(order.filledQty)
                .remainingQty(order.remainingQty)
                .putTradingDay(order.tradingDay)
                .timestamp(timestamp);
            offer(*orderSnapshotPub_, buffer, message.encodedLength() + 8);
        }
        alignas(64) char storage[512];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        quantlink_fin_sbe::CtpOrderSnapshot end;
        end.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putAccountId(accountId)
            .clientOrderId(0)
            .putInstrumentId("")
            .timestamp(timestamp);
        offer(*orderSnapshotPub_, buffer, end.encodedLength() + 8);
    }

    void publishTradeSnapshot(const std::string& accountId,
                              const std::vector<TradeSnapshot>& trades,
                              std::uint64_t timestamp) {
        for (const auto& trade : trades) {
            alignas(64) char storage[2048];
            std::memset(storage, 0, sizeof(storage));
            aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
            quantlink_fin_sbe::CtpTradeSnapshot message;
            message.wrapAndApplyHeader(storage, 0, sizeof(storage))
                .putAccountId(accountId)
                .clientOrderId(trade.clientOrderId)
                .putTradeId(trade.tradeId)
                .putInstrumentId(trade.instrumentId)
                .putExchangeId(trade.exchangeId)
                .side(trade.side == Side::BUY ? quantlink_fin_sbe::Side::BUY
                    : quantlink_fin_sbe::Side::SELL)
                .price(trade.price)
                .qty(trade.qty)
                .putTradingDay(trade.tradingDay)
                .timestamp(timestamp);
            offer(*tradeSnapshotPub_, buffer, message.encodedLength() + 8);
        }
        alignas(64) char storage[512];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        quantlink_fin_sbe::CtpTradeSnapshot end;
        end.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putAccountId(accountId)
            .clientOrderId(0)
            .putTradeId("")
            .timestamp(timestamp);
        offer(*tradeSnapshotPub_, buffer, end.encodedLength() + 8);
    }

    void poll() {
        orderSub_->poll([this](aeron::AtomicBuffer& buffer, aeron::index_t offset,
                              aeron::index_t length, const aeron::Header&) {
            quantlink_fin_sbe::OrderRequestV2 request;
            request.wrapAndApplyHeader(reinterpret_cast<char*>(buffer.buffer()), offset,
                buffer.capacity());
            handleOrderRequest(request);
        }, 10);

        cancelSub_->poll([this](aeron::AtomicBuffer& buffer, aeron::index_t offset,
                                aeron::index_t length, const aeron::Header&) {
            quantlink_fin_sbe::CancelRequestV2 cancel;
            cancel.wrapAndApplyHeader(reinterpret_cast<char*>(buffer.buffer()), offset, buffer.capacity());
            session_.cancelOrder(cancel.clientOrderId());
        }, 10);
    }

    template <typename Request>
    void handleOrderRequest(Request& request) {
        const std::string targetAgent = fixed(request.targetAgentId(), 32);
        const std::string account = fixed(request.accountId(), 16);
        if ((!agentId_.empty() && targetAgent != agentId_)
            || (!boundAccount_.empty() && account != boundAccount_)
            || (expectedFencingToken_ > 0 && request.fencingToken() != expectedFencingToken_)) {
            OrderReport rejected;
            rejected.clientOrderId = request.clientOrderId();
            rejected.requestId = fixed(request.requestId(), 64);
            rejected.strategyKey = fixed(request.strategyKey(), 64);
            rejected.instrumentId = fixed(request.instrumentId(), 32);
            rejected.status = "REJECTED";
            rejected.reason = !agentId_.empty() && targetAgent != agentId_ ? "WRONG_AGENT"
                : !boundAccount_.empty() && account != boundAccount_ ? "ACCOUNT_NOT_BOUND"
                : "STALE_FENCING_TOKEN";
            publishOrder(rejected);
            return;
        }

        OrderRequest order;
        order.clientOrderId = request.clientOrderId();
        order.requestId = fixed(request.requestId(), 64);
        order.strategyKey = fixed(request.strategyKey(), 64);
        order.instrumentId = fixed(request.instrumentId(), 32);
        order.side = request.side() == quantlink_fin_sbe::Side::BUY ? Side::BUY : Side::SELL;
        const auto offsetValue = request.offsetFlag();
        order.offsetFlag = offsetValue == quantlink_fin_sbe::Offset::CLOSE ? "CLOSE"
            : offsetValue == quantlink_fin_sbe::Offset::CLOSE_TODAY ? "CLOSE_TODAY"
            : offsetValue == quantlink_fin_sbe::Offset::CLOSE_YESTERDAY ? "CLOSE_YESTERDAY"
            : "OPEN";
        order.price = request.price();
        order.qty = request.qty();
        order.market = request.orderType() == quantlink_fin_sbe::OrderType::MARKET;
        const auto tif = request.timeInForce();
        order.timeInForce = tif == quantlink_fin_sbe::TimeInForce::FAK ? "FAK"
            : tif == quantlink_fin_sbe::TimeInForce::FOK ? "FOK"
            : tif == quantlink_fin_sbe::TimeInForce::IOC ? "IOC" : "DAY";
        const OrderReport ack = session_.placeOrder(order);
        if (ack.status == "SENT" || ack.status == "REJECTED") {
            OrderReport immediate = ack;
            if (immediate.status == "SENT") {
                immediate.status = "OPEN";
            }
            publishOrder(immediate);
        }
    }

    bool connected() const {
        return mdPub_->isConnected() && updatePub_->isConnected()
            && tradePub_->isConnected() && orderSub_->isConnected()
            && cancelSub_->isConnected();
    }

    void close() {
        mdPub_.reset();
        updatePub_.reset();
        tradePub_.reset();
        positionPub_.reset();
        accountPub_.reset();
        orderSnapshotPub_.reset();
        tradeSnapshotPub_.reset();
        orderSub_.reset();
        cancelSub_.reset();
        aeron_.reset();
    }

private:
    static std::string fixed(const char* data, std::size_t size) {
        std::size_t length = 0;
        while (length < size && data[length] != '\0') ++length;
        return std::string(data, length);
    }

    std::shared_ptr<aeron::Publication> findPublication(std::int64_t id) {
        std::shared_ptr<aeron::Publication> publication;
        while (!(publication = aeron_->findPublication(id))) {
            std::this_thread::yield();
        }
        return publication;
    }

    std::shared_ptr<aeron::Subscription> findSubscription(std::int64_t id) {
        std::shared_ptr<aeron::Subscription> subscription;
        while (!(subscription = aeron_->findSubscription(id))) {
            std::this_thread::yield();
        }
        // A subscription is usable before the first publisher connects. Not
        // waiting here lets ORS come up before strategy runners are started.
        return subscription;
    }

    void offer(aeron::Publication& publication, aeron::AtomicBuffer& buffer, aeron::index_t length) {
        aeron::BusySpinIdleStrategy idle;
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(5);
        while (publication.offer(buffer, 0, length) < 0L) {
            if (std::chrono::steady_clock::now() > deadline) {
                throw std::runtime_error("Aeron backpressure on stream "
                    + std::to_string(publication.streamId()) + " for more than 5s");
            }
            idle.idle();
        }
    }

    void publishTick(const Tick& tick) {
        alignas(64) char storage[65536];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        quantlink_fin_sbe::MarketData message;
        message.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putInstrumentId(tick.instrumentId)
            .timestamp(tick.timestampNanos)
            .lastPrice(tick.lastPrice)
            .volume(tick.volume)
            .openInterest(tick.openInterest)
            .synthetic(0);
        auto& bids = message.bidsCount(Tick::DEPTH);
        for (int i = 0; i < Tick::DEPTH; i++) {
            bids.next().price(tick.bidPrices[i]).qty(tick.bidQtys[i]);
        }
        auto& asks = message.asksCount(Tick::DEPTH);
        for (int i = 0; i < Tick::DEPTH; i++) {
            asks.next().price(tick.askPrices[i]).qty(tick.askQtys[i]);
        }
        // Market data is a loss-tolerant stream. If no subscriber is attached
        // (for example the control plane is restarting), drop the tick instead
        // of blocking the CTP callback and killing the ORS on backpressure.
        mdPub_->offer(buffer, 0, message.encodedLength() + 8);
    }

    void publishOrder(const OrderReport& report) {
        alignas(64) char storage[65536];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        std::string reason = report.status == "OPEN" ? "ACCEPTED"
            : report.status == "CANCEL_FAILED" ? ("CANCEL_FAILED:" + report.reason)
            : report.reason;
        quantlink_fin_sbe::OrderUpdateV2 message;
        message.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .clientOrderId(report.clientOrderId)
            .putExchangeOrderId(report.instrumentId)
            .status(status(report.status))
            .filledQty(report.filledQty)
            .remainingQty(report.remainingQty)
            .avgPrice(report.avgPrice)
            .putReason(reason)
            .timestamp(epochNanos())
            .putRequestId(report.requestId)
            .putStrategyKey(report.strategyKey)
            .sequence(nextOrderSequence())
            .putAccountId(boundAccount_)
            .deploymentId(0)
            .deploymentGeneration(0)
            .putRouteId("")
            .orderEpoch(0)
            .fencingToken(expectedFencingToken_)
            .putEnvironment("SHADOW");
        offer(*updatePub_, buffer, message.encodedLength() + 8);
    }

    void publishTrade(const TradeReport& trade) {
        alignas(64) char storage[65536];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        std::string tradeId = trade.tradeId.empty()
            ? "CTP-" + std::to_string(trade.clientOrderId) : trade.tradeId;
        if (tradeId.size() > 31) tradeId.resize(31);
        quantlink_fin_sbe::TradeV2 message;
        message.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putTradeId(tradeId)
            .clientOrderId(trade.clientOrderId)
            .putInstrumentId(trade.instrumentId)
            .side(trade.side == Side::BUY ? quantlink_fin_sbe::Side::BUY
                : quantlink_fin_sbe::Side::SELL)
            .price(trade.price)
            .qty(trade.qty)
            .timestamp(trade.timestampNanos)
            .putRequestId(trade.requestId)
            .putStrategyKey(trade.strategyKey)
            .putAccountId(boundAccount_)
            .deploymentId(0)
            .deploymentGeneration(0)
            .putRouteId("")
            .orderEpoch(0)
            .fencingToken(expectedFencingToken_)
            .putEnvironment("SHADOW");
        offer(*tradePub_, buffer, message.encodedLength() + 8);
    }

    std::uint64_t nextOrderSequence() {
        const std::uint64_t sequence = orderEventSequence_.fetch_add(1) + 1;
        const std::string tmp = std::string(kOrderSequenceFile) + ".tmp";
        std::ofstream out(tmp, std::ios::trunc);
        if (out) {
            out << sequence;
            out.flush();
            if (out.good()) {
                std::rename(tmp.c_str(), kOrderSequenceFile);
            }
        }
        return sequence;
    }

    void loadOrderSequence() {
        std::ifstream in(kOrderSequenceFile);
        std::uint64_t sequence = 0;
        if (in >> sequence) {
            orderEventSequence_.store(sequence);
        }
    }

    static quantlink_fin_sbe::OrderStatus::Value status(const std::string& value) {
        if (value == "FILLED") return quantlink_fin_sbe::OrderStatus::FILLED;
        if (value == "PARTIAL") return quantlink_fin_sbe::OrderStatus::PARTIAL;
        if (value == "CANCELED") return quantlink_fin_sbe::OrderStatus::CANCELED;
        if (value == "REJECTED" || value == "CANCEL_FAILED") return quantlink_fin_sbe::OrderStatus::REJECTED;
        if (value == "OPEN") return quantlink_fin_sbe::OrderStatus::NEW;
        return quantlink_fin_sbe::OrderStatus::NEW;
    }

    CtpSession& session_;
    std::shared_ptr<aeron::Aeron> aeron_;
    std::shared_ptr<aeron::Publication> mdPub_;
    std::shared_ptr<aeron::Publication> updatePub_;
    std::shared_ptr<aeron::Publication> tradePub_;
    std::shared_ptr<aeron::Publication> positionPub_;
    std::shared_ptr<aeron::Publication> accountPub_;
    std::shared_ptr<aeron::Publication> orderSnapshotPub_;
    std::shared_ptr<aeron::Publication> tradeSnapshotPub_;
    std::shared_ptr<aeron::Subscription> orderSub_;
    std::shared_ptr<aeron::Subscription> cancelSub_;
    std::string agentId_;
    std::string boundAccount_;
    long expectedFencingToken_{0};
    static constexpr const char* kOrderSequenceFile = "./ctp_order_event_seq.tsv";
    std::atomic<std::uint64_t> orderEventSequence_{0};
};

}  // namespace qf
