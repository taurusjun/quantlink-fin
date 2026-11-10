#include <cassert>
#include <cstring>
#include <iostream>
#include <string>

#include "quantlink_fin_sbe/Instrument.h"
#include "quantlink_fin_sbe/MarketData.h"
#include "quantlink_fin_sbe/MessageHeader.h"
#include "quantlink_fin_sbe/OrderRequest.h"
#include "quantlink_fin_sbe/OrderRequestV2.h"

using namespace quantlink_fin_sbe;

static std::string fixed(const char *p, std::size_t n) {
    std::size_t len = 0;
    while (len < n && p[len] != '\0') ++len;
    return std::string(p, len);
}

int main() {
    alignas(64) char buffer[4096];
    std::memset(buffer, 0, sizeof(buffer));

    Instrument instrument;
    instrument.wrapAndApplyHeader(buffer, 0, sizeof(buffer))
        .putInstrumentId("au2612C920")
        .putExchange("SHFE")
        .instrumentType(InstrumentType::OPTION)
        .putProduct("au")
        .putUnderlyingId("au2612")
        .expiry(202612)
        .strike(920.0)
        .callPut(CallPut::CALL)
        .multiplier(1000)
        .tickSize(0.02)
        .lotSize(1);

    Instrument decoded;
    decoded.wrapAndApplyHeader(buffer, 0, sizeof(buffer));
    assert(fixed(decoded.instrumentId(), 32) == "au2612C920");
    assert(fixed(decoded.exchange(), 8) == "SHFE");
    assert(decoded.instrumentType() == InstrumentType::OPTION);
    assert(fixed(decoded.product(), 16) == "au");
    assert(fixed(decoded.underlyingId(), 32) == "au2612");
    assert(decoded.expiry() == 202612);
    assert(decoded.strike() == 920.0);
    assert(decoded.callPut() == CallPut::CALL);
    assert(decoded.multiplier() == 1000);
    assert(decoded.tickSize() == 0.02);
    assert(decoded.lotSize() == 1);

    std::memset(buffer, 0, sizeof(buffer));
    OrderRequestV2 v2;
    v2.wrapAndApplyHeader(buffer, 0, sizeof(buffer))
        .clientOrderId(42)
        .putInstrumentId("ag2612")
        .side(Side::BUY)
        .offsetFlag(Offset::OPEN)
        .orderType(OrderType::LIMIT)
        .timeInForce(TimeInForce::DAY)
        .price(11800)
        .qty(2)
        .putAccountId("SIMVENUE-001")
        .strategyId(0)
        .timestamp(1760000000000000000ULL)
        .putTargetAgentId("agent-simvenue-01")
        .putRouteId("ors-simvenue-001")
        .fencingToken(7)
        .putRequestId("req-v2")
        .putStrategyKey("PAIR-SIMVENUE-MW9C01BR")
        .putBookId("book-1")
        .putCounterpartyId("SIMVENUE")
        .putExchange("SHFE")
        .deploymentId(25)
        .deploymentGeneration(3)
        .orderEpoch(9)
        .putEnvironment("SHADOW");
    OrderRequestV2 v2Decoded;
    v2Decoded.wrapAndApplyHeader(buffer, 0, sizeof(buffer));
    assert(OrderRequestV2::sbeTemplateId() == 20);
    assert(v2Decoded.clientOrderId() == 42);
    assert(fixed(v2Decoded.instrumentId(), 32) == "ag2612");
    assert(v2Decoded.fencingToken() == 7);
    assert(v2Decoded.deploymentId() == 25);
    assert(v2Decoded.deploymentGeneration() == 3);
    assert(v2Decoded.orderEpoch() == 9);

    std::memset(buffer, 0, sizeof(buffer));
    MarketData md;
    md.wrapAndApplyHeader(buffer, 0, sizeof(buffer))
        .putInstrumentId("au2612")
        .timestamp(1760000000000000000ULL)
        .lastPrice(918.42)
        .volume(12345)
        .openInterest(6789.0)
        .synthetic(0);

    auto &bids = md.bidsCount(2);
    bids.next().price(918.40).qty(5);
    bids.next().price(918.38).qty(7);

    auto &asks = md.asksCount(2);
    asks.next().price(918.44).qty(4);
    asks.next().price(918.46).qty(9);

    MarketData mdDecoded;
    mdDecoded.wrapAndApplyHeader(buffer, 0, sizeof(buffer));
    assert(fixed(mdDecoded.instrumentId(), 32) == "au2612");
    assert(mdDecoded.lastPrice() == 918.42);
    assert(mdDecoded.volume() == 12345);

    auto &bidView = mdDecoded.bids();
    int bidCount = 0;
    while (bidView.hasNext()) {
        auto &b = bidView.next();
        assert(b.price() > 0.0);
        ++bidCount;
    }
    assert(bidCount == 2);

    std::memset(buffer, 0, sizeof(buffer));
    OrderRequest order;
    order.wrapAndApplyHeader(buffer, 0, sizeof(buffer))
        .clientOrderId(900000001ULL)
        .putInstrumentId("au2612C920")
        .side(Side::BUY)
        .offsetFlag(Offset::OPEN)
        .orderType(OrderType::LIMIT)
        .timeInForce(TimeInForce::DAY)
        .price(15.82)
        .qty(2)
        .putAccountId("TEST-001")
        .strategyId(1)
        .timestamp(1760000000000000000ULL);

    OrderRequest orderDecoded;
    orderDecoded.wrapAndApplyHeader(buffer, 0, sizeof(buffer));
    assert(orderDecoded.clientOrderId() == 900000001ULL);
    assert(fixed(orderDecoded.instrumentId(), 32) == "au2612C920");
    assert(orderDecoded.side() == Side::BUY);
    assert(orderDecoded.offsetFlag() == Offset::OPEN);
    assert(orderDecoded.price() == 15.82);
    assert(orderDecoded.qty() == 2);

    std::cout << "C++ SBE codec OK" << std::endl;
    return 0;
}
