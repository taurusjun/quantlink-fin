#pragma once

#include "ctp_log.h"

#include "ctp_order_semantics.h"
#include "ctp_runtime.h"
#include "ctp_session.h"

#include <Aeron.h>

#include <algorithm>
#include <array>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <map>
#include <ctime>
#include <iostream>
#include <atomic>
#include <deque>
#include <mutex>
#include <vector>
#include <memory>
#include <set>
#include <stdexcept>
#include <string>
#include <thread>

#include "quantlink_fin_sbe/AccountSnapshot.h"
#include "quantlink_fin_sbe/CancelRequestV2.h"
#include "quantlink_fin_sbe/CtpOrderSnapshot.h"
#include "quantlink_fin_sbe/CtpTradeSnapshot.h"
#include "quantlink_fin_sbe/MarketDataV2.h"
#include "quantlink_fin_sbe/MessageHeader.h"
#include "quantlink_fin_sbe/OrderRequest.h"
#include "quantlink_fin_sbe/OrderRequestV2.h"
#include "quantlink_fin_sbe/OrderUpdateV2.h"
#include "quantlink_fin_sbe/PositionSnapshotV2.h"
#include "quantlink_fin_sbe/TradeV2.h"
#include "quantlink_fin_sbe/VenueSession.h"
#include "quantlink_fin_sbe/GatewayState.h"
#include "quantlink_fin_sbe/SettlementState.h"
#include "quantlink_fin_sbe/VenueSessionState.h"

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
                   EventQueue& eventQueue, LatencyMetrics& metrics,
                   AsyncFileWriter& fileWriter,
                   int mdStream = 1001, int orderStream = 2001,
                   int updateStream = 2002, int tradeStream = 2003,
                   int cancelStream = 2004, std::string agentId = "",
                   std::string boundAccount = "", long expectedFencingToken = 0,
                   int positionStream = 2006, int accountStream = 2007,
                   int orderSnapshotStream = 2008, int tradeSnapshotStream = 2009,
                   std::string venueId = "", std::string environment = "SHADOW",
                   std::string mdChannel = "aeron:ipc",
                   std::string orderChannel = "aeron:ipc",
                   std::string cancelChannel = "aeron:ipc",
                   std::string updateChannel = "aeron:ipc",
                   std::string tradeChannel = "aeron:ipc",
                   std::string positionChannel = "aeron:ipc",
                   std::string accountChannel = "aeron:ipc",
                   std::string orderSnapshotChannel = "aeron:ipc",
                   std::string tradeSnapshotChannel = "aeron:ipc",
                   int sessionStream = 4100,
                   std::string sessionChannel = "aeron:ipc",
                   std::string orsId = "")
        : session_(session), eventQueue_(eventQueue), metrics_(metrics),
          fileWriter_(fileWriter), agentId_(std::move(agentId)),
          boundAccount_(std::move(boundAccount)),
          venueId_(std::move(venueId)), environment_(std::move(environment)),
          publicationEpoch_(epochNanos()),
          expectedFencingToken_(expectedFencingToken), orsId_(std::move(orsId)) {
        loadOrderSequence();
        if (orsId_.empty()) orsId_ = agentId_;
        mdStream_ = mdStream; orderStream_ = orderStream; updateStream_ = updateStream;
        tradeStream_ = tradeStream; positionStream_ = positionStream; accountStream_ = accountStream;
        aeron::Context context;
        context.aeronDir(dir);
        context.preTouchMappedMemory(true);
        // The default Aeron handler calls exit() from the conductor thread.
        // That runs static destructors while the CTP callback threads are still
        // alive and crashed inside libthosttraderapi_se (SIGSEGV). Record the
        // failure instead and let main shut CTP down in the correct order.
        context.errorHandler([this](const std::exception& ex) {
            fatal_.store(true, std::memory_order_relaxed);
            qf::log::error("ctp.transport.aeron_media_driver_error",
                {{"message", "Aeron media driver error"}, {"error", ex.what()}});
        });
        aeron_ = aeron::Aeron::connect(context);
        mdPub_ = findPublication(aeron_->addPublication(mdChannel, mdStream));
        updatePub_ = findPublication(aeron_->addPublication(updateChannel, updateStream));
        tradePub_ = findPublication(aeron_->addPublication(tradeChannel, tradeStream));
        orderSub_ = findSubscription(aeron_->addSubscription(orderChannel, orderStream));
        cancelSub_ = findSubscription(aeron_->addSubscription(cancelChannel, cancelStream));
        positionPub_ = findPublication(aeron_->addPublication(positionChannel, positionStream));
        accountPub_ = findPublication(aeron_->addPublication(accountChannel, accountStream));
        orderSnapshotPub_ = findPublication(
            aeron_->addPublication(orderSnapshotChannel, orderSnapshotStream));
        tradeSnapshotPub_ = findPublication(
            aeron_->addPublication(tradeSnapshotChannel, tradeSnapshotStream));
        sessionPub_ = findPublication(aeron_->addPublication(sessionChannel, sessionStream));

        session_.setTickHandler([this](const Tick& tick) {
            if (closing_.load(std::memory_order_acquire)) return;
            const auto receivedAt = SteadyClock::now();
            eventQueue_.pushLow([this, tick, receivedAt] {
                if (closing_.load(std::memory_order_acquire)) return;
                publishTick(tick);
                metrics_.observeSince(MetricId::TickToAeron, receivedAt);
            });
        });
        session_.setReportHandler([this](const OrderReport& report) {
            if (closing_.load(std::memory_order_acquire)) return;
            const auto receivedAt = SteadyClock::now();
            if (!eventQueue_.pushHigh([this, report, receivedAt] {
                    if (closing_.load(std::memory_order_acquire)) return;
                    publishOrder(report);
                    metrics_.observeSince(MetricId::ReportToAeron, receivedAt);
                })) {
                metrics_.increment(CounterId::HighRejected);
                fatal_.store(true, std::memory_order_relaxed);
                qf::log::critical("ctp.transport.order_report_dropped",
                    {{"message", "high-priority queue full; order report dropped"},
                     {"client_order_id", report.clientOrderId}});
            }
        });
        session_.setTradeHandler([this](const TradeReport& trade) {
            if (closing_.load(std::memory_order_acquire)) return;
            const auto receivedAt = SteadyClock::now();
            if (!eventQueue_.pushHigh([this, trade, receivedAt] {
                    if (closing_.load(std::memory_order_acquire)) return;
                    publishTrade(trade);
                    metrics_.observeSince(MetricId::TradeToAeron, receivedAt);
                })) {
                metrics_.increment(CounterId::HighRejected);
                fatal_.store(true, std::memory_order_relaxed);
                qf::log::critical("ctp.transport.trade_report_dropped",
                    {{"message", "high-priority queue full; trade report dropped"},
                     {"client_order_id", trade.clientOrderId}});
            }
        });
        qf::log::info("ctp.transport.aeron_connected", {
            {"message", "Aeron bridge connected"},
            {"dir", dir},
            {"order_stream", orderStream},
            {"update_stream", updateStream},
            {"trade_stream", tradeStream},
            {"account_stream", accountStream},
            {"position_stream", positionStream},
            {"order_snapshot_stream", orderSnapshotStream},
            {"trade_snapshot_stream", tradeSnapshotStream},
            {"session_stream", sessionStream},
        });
        publishSession();
    }

    void publishPositions(const std::string& accountId, const std::vector<PositionSnapshot>& positions) {
        const std::string snapshotId = std::to_string(epochNanos());
        for (const auto& position : positions) {
            alignas(64) char storage[2048];
            std::memset(storage, 0, sizeof(storage));
            aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
            quantlink_fin_sbe::PositionSnapshotV2 message;
            message.wrapAndApplyHeader(storage, 0, sizeof(storage))
                .putAccountId(accountId)
                .putInstrumentId(position.instrumentId)
                .putEnvironment(environment_)
                .putSnapshotId(snapshotId)
                .source(quantlink_fin_sbe::DataSource::CTP)
                .putCounterpartyId(venueId_)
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
                .fencingToken(expectedFencingToken_)
                .settlementPrice(position.settlementPrice);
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
            .putEnvironment(environment_)
            .putSnapshotId(snapshotId)
            .source(quantlink_fin_sbe::DataSource::CTP)
            .putCounterpartyId(venueId_)
            .timestamp(epochNanos())
            .deploymentId(0)
            .deploymentGeneration(0)
            .orderEpoch(0)
            .fencingToken(expectedFencingToken_);
        offer(*positionPub_, buffer, end.encodedLength() + 8);
    }

    void publishAccount(const std::string& accountId, const AccountSnapshot& account) {
        const std::string snapshotId = std::to_string(epochNanos());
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
            .withdraw(account.withdraw)
            .putCounterpartyId(venueId_)
            .putEnvironment(environment_)
            .putSnapshotId(snapshotId)
            .putTradingDay(currentTradingDay())
            .staleAfterMs(5000);
        qf::log::info("ctp.transport.account_offer", {
            {"message", "account snapshot offer"},
            {"stream_id", accountPub_->streamId()},
            {"connected", accountPub_->isConnected()},
        });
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
            const auto tradeIdField = fixedField<32>(trade.tradeId);
            message.wrapAndApplyHeader(storage, 0, sizeof(storage))
                .putAccountId(accountId)
                .clientOrderId(trade.clientOrderId)
                .putTradeId(tradeIdField.data())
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
        const auto emptyTradeId = fixedField<32>("");
        quantlink_fin_sbe::CtpTradeSnapshot end;
        end.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putAccountId(accountId)
            .clientOrderId(0)
            .putTradeId(emptyTradeId.data())
            .timestamp(timestamp);
        offer(*tradeSnapshotPub_, buffer, end.encodedLength() + 8);
    }

    int poll() {
        drainOutbound();
        publishSessionIfDue();
        flushSequenceIfDirty();
        reportDrops();
        int processed = 0;
        processed += orderSub_->poll([this](aeron::AtomicBuffer& buffer, aeron::index_t offset,
                                           aeron::index_t length, const aeron::Header&) {
            const auto started = SteadyClock::now();
            quantlink_fin_sbe::OrderRequestV2 request;
            request.wrapAndApplyHeader(reinterpret_cast<char*>(buffer.buffer()), offset,
                buffer.capacity());
            handleOrderRequest(request);
            metrics_.observeSince(MetricId::OrderQueueToCtp, started);
        }, 10);

        processed += cancelSub_->poll([this](aeron::AtomicBuffer& buffer, aeron::index_t offset,
                                            aeron::index_t length, const aeron::Header&) {
            const auto started = SteadyClock::now();
            quantlink_fin_sbe::CancelRequestV2 cancel;
            cancel.wrapAndApplyHeader(reinterpret_cast<char*>(buffer.buffer()), offset, buffer.capacity());
            const std::string cancelVenue = fixed(cancel.counterpartyId(), 32);
            const std::string cancelAccount = fixed(cancel.accountId(), 16);
            const bool staleFencing = expectedFencingToken_ > 0
                && cancel.fencingToken() != static_cast<std::uint64_t>(expectedFencingToken_);
            if ((!venueId_.empty() && cancelVenue != venueId_)
                || (!boundAccount_.empty() && cancelAccount != boundAccount_)
                || staleFencing) {
                OrderReport rejected;
                rejected.clientOrderId = cancel.clientOrderId();
                rejected.status = "REJECTED";
                rejected.reason = !venueId_.empty() && cancelVenue != venueId_ ? "WRONG_VENUE"
                    : !boundAccount_.empty() && cancelAccount != boundAccount_ ? "ACCOUNT_NOT_BOUND"
                    : "STALE_FENCING_TOKEN";
                publishOrder(rejected);
            } else {
                session_.cancelOrder(cancel.clientOrderId());
            }
            metrics_.observeSince(MetricId::OrderQueueToCtp, started);
        }, 10);
        if (processed > 0) drainOutbound();
        return processed;
    }

    template <typename Request>
    void handleOrderRequest(Request& request) {
        const std::string targetAgent = fixed(request.targetAgentId(), 32);
        const std::string account = fixed(request.accountId(), 16);
        const std::string requestVenue = fixed(request.counterpartyId(), 32);
        if ((!agentId_.empty() && targetAgent != agentId_)
            || (!boundAccount_.empty() && account != boundAccount_)
            || (!venueId_.empty() && requestVenue != venueId_)
            || (expectedFencingToken_ > 0 && request.fencingToken() != expectedFencingToken_)) {
            OrderReport rejected;
            rejected.clientOrderId = request.clientOrderId();
            rejected.requestId = fixed(request.requestId(), 64);
            rejected.strategyKey = fixed(request.strategyKey(), 64);
            rejected.instrumentId = fixed(request.instrumentId(), 32);
            rejected.status = "REJECTED";
            rejected.reason = !agentId_.empty() && targetAgent != agentId_ ? "WRONG_AGENT"
                : !boundAccount_.empty() && account != boundAccount_ ? "ACCOUNT_NOT_BOUND"
                : !venueId_.empty() && requestVenue != venueId_ ? "WRONG_VENUE"
                : "STALE_FENCING_TOKEN";
            publishOrder(rejected);
            return;
        }

        OrderRequest order;
        order.clientOrderId = request.clientOrderId();
        order.requestId = fixed(request.requestId(), 64);
        order.strategyKey = fixed(request.strategyKey(), 64);
        order.deploymentId = request.deploymentId();
        order.deploymentGeneration = request.deploymentGeneration();
        order.orderEpoch = request.orderEpoch();
        order.routeId = fixed(request.routeId(), 32);
        order.environment = fixed(request.environment(), 8);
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

    bool fatal() const { return fatal_.load(std::memory_order_relaxed); }

    void publishSession() {
        if (!sessionPub_) return;
        const std::string day = session_.tradingDay();
        if (day.empty()) {
            return; // session not READY or CTP has not assigned a trading day
        }
        alignas(64) char storage[65536];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        quantlink_fin_sbe::VenueSession message;
        message.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putCounterpartyId(venueId_)
            .putAccountId(boundAccount_)
            .putOrsId(orsId_.empty() ? agentId_ : orsId_)
            .sourceSessionId(currentSourceSessionId())
            .sourcePublicationEpoch(publicationEpoch_)
            .fencingToken(static_cast<std::uint64_t>(expectedFencingToken_))
            .putTradingDay(day)
            .loginState(loginState())
            .settlementState(quantlink_fin_sbe::SettlementState::NONE)
            .leaseExpiry(0)
            .putAdapterSessionId(std::to_string(currentSourceSessionId()))
            .state(venueSessionState())
            .putReason("")
            .timestamp(epochNanos());
        auto &seqs = message.lastSeqByStreamCount(6);
        seqs.next().streamId(static_cast<std::uint64_t>(mdStream_)).lastSeq(0);
        seqs.next().streamId(static_cast<std::uint64_t>(orderStream_))
            .lastSeq(orderEventSequence_.load(std::memory_order_relaxed));
        seqs.next().streamId(static_cast<std::uint64_t>(updateStream_))
            .lastSeq(orderEventSequence_.load(std::memory_order_relaxed));
        seqs.next().streamId(static_cast<std::uint64_t>(tradeStream_)).lastSeq(0);
        seqs.next().streamId(static_cast<std::uint64_t>(positionStream_)).lastSeq(0);
        seqs.next().streamId(static_cast<std::uint64_t>(accountStream_)).lastSeq(0);
        offer(*sessionPub_, buffer, message.encodedLength() + 8);
        lastSessionPublish_ = std::chrono::steady_clock::now();
    }

    void publishSessionIfDue() {
        const auto now = std::chrono::steady_clock::now();
        if (now - lastSessionPublish_ < std::chrono::seconds(5)) return;
        publishSession();
    }

    quantlink_fin_sbe::GatewayState::Value loginState() const {
        switch (session_.state()) {
            case SessionState::READY: return quantlink_fin_sbe::GatewayState::UP;
            case SessionState::AUTHENTICATED: return quantlink_fin_sbe::GatewayState::UP;
            case SessionState::CONNECTING: return quantlink_fin_sbe::GatewayState::CONNECTING;
            default: return quantlink_fin_sbe::GatewayState::DOWN;
        }
    }

    quantlink_fin_sbe::VenueSessionState::Value venueSessionState() const {
        switch (session_.state()) {
            case SessionState::READY: return quantlink_fin_sbe::VenueSessionState::READY;
            case SessionState::AUTHENTICATED:
            case SessionState::CONNECTING: return quantlink_fin_sbe::VenueSessionState::STARTING;
            default: return quantlink_fin_sbe::VenueSessionState::LOST;
        }
    }

    void close() {
        if (closing_.exchange(true, std::memory_order_acq_rel)) return;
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

    template <std::size_t N>
    static std::array<char, N> fixedField(const std::string& value) {
        std::array<char, N> out{};
        const std::size_t length = std::min(value.size(), N - 1);
        std::copy_n(value.data(), length, out.data());
        return out;
    }

    std::shared_ptr<aeron::Publication> findPublication(std::int64_t id) {
        std::shared_ptr<aeron::Publication> publication;
        while (!(publication = aeron_->findPublication(id))) {
            if (fatal_.load(std::memory_order_relaxed)) {
                throw std::runtime_error("Aeron media driver unavailable while finding publication");
            }
            // Avoid busy-spinning while the media driver creates the publication.
            std::this_thread::sleep_for(std::chrono::microseconds(100));
        }
        return publication;
    }

    std::shared_ptr<aeron::Subscription> findSubscription(std::int64_t id) {
        std::shared_ptr<aeron::Subscription> subscription;
        while (!(subscription = aeron_->findSubscription(id))) {
            if (fatal_.load(std::memory_order_relaxed)) {
                throw std::runtime_error("Aeron media driver unavailable while finding subscription");
            }
            // Avoid busy-spinning while the media driver creates the subscription.
            std::this_thread::sleep_for(std::chrono::microseconds(100));
        }
        // A subscription is usable before the first publisher connects. Not
        // waiting here lets ORS come up before strategy runners are started.
        return subscription;
    }

    /**
     * P0-07: the CTP callback must never block on Aeron. Order updates and
     * trades are queued and drained from poll(); the queue is bounded so a
     * dead consumer cannot exhaust memory, and drops are counted.
     */
    void offer(aeron::Publication& publication, aeron::AtomicBuffer& buffer, aeron::index_t length) {
        std::lock_guard<std::mutex> lock(outboundMutex_);
        if (outbound_.size() >= kMaxOutbound) {
            outboundDropped_.fetch_add(1, std::memory_order_relaxed);
            fatal_.store(true, std::memory_order_relaxed);
            qf::log::critical("ctp.transport.outbound_queue_full", {
                {"message", "outbound queue full; ordering process shutdown"},
                {"max_outbound", kMaxOutbound},
            });
            return;
        }
        std::vector<std::uint8_t> copy(static_cast<std::size_t>(length));
        buffer.getBytes(0, copy.data(), length);
        outbound_.push_back(Outbound{&publication, std::move(copy)});
    }

    void drainOutbound() {
        std::lock_guard<std::mutex> lock(outboundMutex_);
        std::deque<Outbound> pending;
        pending.swap(outbound_);
        std::deque<Outbound> retry;
        std::set<aeron::Publication*> blocked;
        while (!pending.empty()) {
            Outbound item = std::move(pending.front());
            pending.pop_front();
            aeron::Publication* publication = item.publication;
            if (blocked.count(publication) != 0) {
                retry.push_back(std::move(item));
                continue;
            }
            aeron::AtomicBuffer buffer(item.bytes.data(), item.bytes.size());
            const long result = publication->offer(buffer, 0,
                static_cast<aeron::index_t>(item.bytes.size()));
            if (result >= 0L) continue;
            if (result != aeron::BACK_PRESSURED && result != aeron::NOT_CONNECTED
                && result != aeron::ADMIN_ACTION) {
                // Publication closed. Do not silently discard execution state:
                // fail-stop so supervision can restart and reconcile snapshots.
                outboundDropped_.fetch_add(1, std::memory_order_relaxed);
                fatal_.store(true, std::memory_order_relaxed);
                qf::log::critical("ctp.transport.execution_publication_closed",
                    {{"message", "execution publication closed; ordering process shutdown"}});
                retry.push_back(std::move(item));
                while (!pending.empty()) {
                    retry.push_back(std::move(pending.front()));
                    pending.pop_front();
                }
                outbound_.swap(retry);
                return;
            }
            blocked.insert(publication);
            retry.push_back(std::move(item));
        }
        outbound_.swap(retry);
    }

    void publishTick(const Tick& tick) {
        if (closing_.load(std::memory_order_acquire)) return;
        auto publication = mdPub_;
        if (!publication) return;
        alignas(64) char storage[65536];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        if (venueId_.empty()) {
            mdDropped_.fetch_add(1, std::memory_order_relaxed);
            return;
        }
        quantlink_fin_sbe::MarketDataV2 message;
        message.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putInstrumentId(tick.instrumentId)
            .timestamp(tick.timestampNanos)
            .lastPrice(tick.lastPrice)
            .volume(tick.volume)
            .openInterest(tick.openInterest)
            .synthetic(0)
            .putCounterpartyId(venueId_)
            .putExchange(tick.exchange)
            .sourceSessionId(currentSourceSessionId())
            .sourcePublicationEpoch(publicationEpoch_)
            .seq(nextMdSeq(tick.instrumentId))
            .publishTime(epochNanos())
            .putEnvironment(environment_)
            .replayEpoch(0)
            .putReplaySessionId("")
            .recordingId(0)
            .framePosition(0)
            .putEngineId("");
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
        // of blocking the CTP callback; drops are counted and reported.
        if (publication->offer(buffer, 0, message.encodedLength() + 8) < 0L) {
            mdDropped_.fetch_add(1, std::memory_order_relaxed);
        }
    }

    void publishOrder(const OrderReport& reportIn) {
        if (closing_.load(std::memory_order_acquire) || !updatePub_) return;
        OrderReport report = reportIn;
        std::string suppression;
        if (!orderState_.apply(report, &suppression)) {
            if (suppression.find("duplicate") != std::string::npos) {
                metrics_.increment(CounterId::DuplicateReports);
            } else {
                metrics_.increment(CounterId::LateReports);
            }
            qf::log::warn("ctp.order.report_suppressed", {
                {"message", "suppressed order report"},
                {"client_order_id", report.clientOrderId},
                {"request_id", report.requestId},
                {"strategy_id", report.strategyKey},
                {"account_id", boundAccount_},
                {"instrument_id", report.instrumentId},
                {"status", report.status},
                {"filled_quantity", report.filledQty},
                {"remaining_quantity", report.remainingQty},
                {"reason", suppression},
            });
            return;
        }
        alignas(64) char storage[65536];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        std::string reason = report.status == "OPEN" ? "ACCEPTED"
            : report.status == "CANCEL_FAILED" ? ("CANCEL_FAILED:" + report.reason)
            : report.reason;
        quantlink_fin_sbe::OrderUpdateV2 message;
        message.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .clientOrderId(report.clientOrderId)
            .putExchangeOrderId(report.orderSysId)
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
            .putCounterpartyId(venueId_)
            .deploymentId(report.deploymentId)
            .deploymentGeneration(report.deploymentGeneration)
            .putRouteId(report.routeId.c_str())
            .orderEpoch(report.orderEpoch)
            .fencingToken(expectedFencingToken_)
            .putEnvironment(report.environment.c_str())
            .sourceSessionId(currentSourceSessionId())
            .sourcePublicationEpoch(publicationEpoch_)
            .eventTime(epochNanos());
        offer(*updatePub_, buffer, message.encodedLength() + 8);
    }

    void publishTrade(const TradeReport& trade) {
        if (closing_.load(std::memory_order_acquire) || !tradePub_) return;
        alignas(64) char storage[65536];
        std::memset(storage, 0, sizeof(storage));
        aeron::AtomicBuffer buffer(reinterpret_cast<std::uint8_t*>(storage), sizeof(storage));
        const std::string tradeId = trade.tradeId.empty()
            ? "CTP-" + std::to_string(trade.clientOrderId) : trade.tradeId;
        const auto tradeIdField = fixedField<32>(tradeId);
        quantlink_fin_sbe::TradeV2 message;
        message.wrapAndApplyHeader(storage, 0, sizeof(storage))
            .putTradeId(tradeIdField.data())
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
            .putCounterpartyId(venueId_)
            .deploymentId(trade.deploymentId)
            .deploymentGeneration(trade.deploymentGeneration)
            .putRouteId(trade.routeId.c_str())
            .orderEpoch(trade.orderEpoch)
            .fencingToken(expectedFencingToken_)
            .putEnvironment(trade.environment.c_str())
            .fee(0)
            .sourceSessionId(currentSourceSessionId())
            .sourcePublicationEpoch(publicationEpoch_);
        offer(*tradePub_, buffer, message.encodedLength() + 8);
    }

    std::uint64_t currentSourceSessionId() const {
        const auto id = session_.sourceSessionId();
        return id == 0 ? 1 : id;
    }

    std::uint64_t nextMdSeq(const std::string& instrumentId) {
        std::lock_guard<std::mutex> lock(mdSeqMutex_);
        return ++mdSeqByInstrument_[instrumentId];
    }

    static std::string currentTradingDay() {
        std::time_t now = std::time(nullptr);
        std::tm tm{};
        localtime_r(&now, &tm);
        char buffer[9];
        std::strftime(buffer, sizeof(buffer), "%Y%m%d", &tm);
        return std::string(buffer);
    }

    std::uint64_t nextOrderSequence() {
        // P0-07: no file IO on the callback path. The value is persisted by
        // poll() at most once per second; a crash may replay a few sequences,
        // which the control plane already tolerates via last_update_seq.
        sequenceDirty_.store(true, std::memory_order_relaxed);
        return orderEventSequence_.fetch_add(1) + 1;
    }

    void flushSequenceIfDirty() {
        if (!sequenceDirty_.exchange(false, std::memory_order_relaxed)) return;
        const auto now = std::chrono::steady_clock::now();
        if (now - lastSequenceFlush_ < std::chrono::seconds(1)) {
            sequenceDirty_.store(true, std::memory_order_relaxed);
            return;
        }
        lastSequenceFlush_ = now;
        const std::uint64_t sequence = orderEventSequence_.load(std::memory_order_relaxed);
        const std::string path = kOrderSequenceFile;
        if (!fileWriter_.submit([path, sequence] {
                std::string error;
                if (!atomicWriteFile(path, std::to_string(sequence), &error)) {
                    qf::log::error("ctp.transport.order_sequence_write_failed",
                        {{"message", "order sequence write failed"},
                         {"path", path},
                         {"error", error}});
                }
            })) {
            sequenceDirty_.store(true, std::memory_order_relaxed);
        }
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
    EventQueue& eventQueue_;
    LatencyMetrics& metrics_;
    AsyncFileWriter& fileWriter_;
    OrderStateTracker orderState_;
    std::atomic<bool> closing_{false};
    std::atomic<bool> fatal_{false};
    std::shared_ptr<aeron::Aeron> aeron_;
    std::shared_ptr<aeron::Publication> mdPub_;
    std::shared_ptr<aeron::Publication> updatePub_;
    std::shared_ptr<aeron::Publication> tradePub_;
    std::shared_ptr<aeron::Publication> positionPub_;
    std::shared_ptr<aeron::Publication> accountPub_;
    std::shared_ptr<aeron::Publication> orderSnapshotPub_;
    std::shared_ptr<aeron::Publication> tradeSnapshotPub_;
    std::shared_ptr<aeron::Publication> sessionPub_;
    std::shared_ptr<aeron::Subscription> orderSub_;
    std::shared_ptr<aeron::Subscription> cancelSub_;
    std::string agentId_;
    std::string boundAccount_;
    std::string venueId_;
    std::string environment_;
    std::string orsId_;
    int mdStream_{};
    int orderStream_{};
    int updateStream_{};
    int tradeStream_{};
    int positionStream_{};
    int accountStream_{};
    std::chrono::steady_clock::time_point lastSessionPublish_{};
    std::uint64_t publicationEpoch_{0};
    std::mutex mdSeqMutex_;
    std::map<std::string, std::uint64_t> mdSeqByInstrument_;
    long expectedFencingToken_{0};
    static constexpr const char* kOrderSequenceFile = "./ctp_order_event_seq.tsv";
    std::atomic<std::uint64_t> orderEventSequence_{0};
    std::atomic<bool> sequenceDirty_{false};
    std::chrono::steady_clock::time_point lastSequenceFlush_{};
    struct Outbound {
        aeron::Publication* publication;
        std::vector<std::uint8_t> bytes;
    };
    static constexpr std::size_t kMaxOutbound = 8192;
    std::mutex outboundMutex_;
    std::deque<Outbound> outbound_;
    std::atomic<std::uint64_t> outboundDropped_{0};
    std::atomic<std::uint64_t> mdDropped_{0};
    std::chrono::steady_clock::time_point lastDropReport_{};

    void reportDrops() {
        const auto now = std::chrono::steady_clock::now();
        if (now - lastDropReport_ < std::chrono::seconds(10)) return;
        lastDropReport_ = now;
        const auto outbound = outboundDropped_.load(std::memory_order_relaxed);
        const auto marketData = mdDropped_.load(std::memory_order_relaxed);
        if (outbound > 0 || marketData > 0) {
            qf::log::warn("ctp.transport.dropped_frames", {
                {"message", "outbound or market data dropped"},
                {"outbound_dropped", outbound},
                {"market_data_dropped", marketData},
            });
        }
    }
};

}  // namespace qf
