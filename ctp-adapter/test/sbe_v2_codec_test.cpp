#include <cassert>
#include <cstdint>
#include <fstream>
#include <iostream>
#include <iterator>
#include <stdexcept>
#include <string>
#include <vector>

#include "quantlink_fin_sbe/MarketDataV2.h"
#include "quantlink_fin_sbe/MessageHeader.h"
#include "quantlink_fin_sbe/VenueSession.h"

using namespace quantlink_fin_sbe;

static std::vector<char> readFile(const char *path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) {
        throw std::runtime_error(std::string("cannot open ") + path);
    }
    return std::vector<char>((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
}

static std::string fixed(const char *p, std::size_t n) {
    std::size_t len = 0;
    while (len < n && p[len] != '\0') ++len;
    return std::string(p, len);
}

int main() {
    const char *base = "backend/shared/sbe/build/sbe-golden/";

    auto mdBytes = readFile((std::string(base) + "marketdata_v2.bin").c_str());
    MarketDataV2 md;
    md.wrapAndApplyHeader(mdBytes.data(), 0, static_cast<std::uint64_t>(mdBytes.size()));
    assert(fixed(md.counterpartyId(), 32) == "SIMNOW");
    assert(fixed(md.exchange(), 8) == "SHFE");
    assert(md.sourceSessionId() == 77);
    assert(md.sourcePublicationEpoch() == 3);
    assert(md.seq() == 42);
    assert(fixed(md.environment(), 16) == "SHADOW");
    assert(md.replayEpoch() == 5);
    assert(fixed(md.replaySessionId(), 64) == "replay-session-1");
    assert(md.recordingId() == 1021);
    assert(md.framePosition() == 33554319);
    assert(fixed(md.engineId(), 64) == "engine-au-1");
    auto &bids = md.bids();
    assert(bids.count() == 1);
    assert(bids.hasNext());
    auto &bid = bids.next();
    assert(bid.price() > 918.39 && bid.price() < 918.41);
    assert(bid.qty() == 5);

    auto sessionBytes = readFile((std::string(base) + "venue_session.bin").c_str());
    VenueSession session;
    session.wrapAndApplyHeader(sessionBytes.data(), 0, static_cast<std::uint64_t>(sessionBytes.size()));
    assert(fixed(session.counterpartyId(), 32) == "SIMNOW");
    assert(fixed(session.accountId(), 16) == "TEST-001");
    assert(fixed(session.orsId(), 32) == "ors-simnow-test-001");
    assert(session.sourceSessionId() == 77);
    assert(session.sourcePublicationEpoch() == 3);
    assert(session.fencingToken() == 1001);
    assert(fixed(session.tradingDay(), 8) == "20261112");
    assert(session.loginState() == GatewayState::UP);
    assert(session.settlementState() == SettlementState::SETTLED);
    assert(session.state() == VenueSessionState::READY);
    assert(fixed(session.adapterSessionId(), 64) == "ctp-session-77");
    auto &seq = session.lastSeqByStream();
    assert(seq.count() == 2);
    assert(seq.hasNext());
    auto &first = seq.next();
    assert(first.streamId() == 1100);
    assert(first.lastSeq() == 100);
    assert(seq.hasNext());
    auto &second = seq.next();
    assert(second.streamId() == 2102);
    assert(second.lastSeq() == 7);

    std::cout << "SBE V2 codec OK\n";
    return 0;
}
