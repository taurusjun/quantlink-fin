#include <cassert>
#include <cstdint>
#include <fstream>
#include <iostream>
#include <string>
#include <vector>

#include "quantlink_fin_sbe/Instrument.h"
#include "quantlink_fin_sbe/OrderRequest.h"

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

    auto instrumentBytes = readFile((std::string(base) + "instrument.bin").c_str());
    assert(instrumentBytes.size() > 128);

    Instrument instrument;
    instrument.wrapAndApplyHeader(instrumentBytes.data(), 0, instrumentBytes.size());
    assert(fixed(instrument.instrumentId(), 32) == "au2612C920");
    assert(fixed(instrument.exchange(), 8) == "SHFE");
    assert(instrument.instrumentType() == InstrumentType::OPTION);
    assert(fixed(instrument.underlyingId(), 32) == "au2612");
    assert(instrument.strike() == 920.0);
    assert(instrument.callPut() == CallPut::CALL);

    auto orderBytes = readFile((std::string(base) + "order.bin").c_str());
    assert(orderBytes.size() > 128);

    OrderRequest order;
    order.wrapAndApplyHeader(orderBytes.data(), 0, orderBytes.size());
    assert(order.clientOrderId() == 900000001ULL);
    assert(fixed(order.instrumentId(), 32) == "au2612C920");
    assert(order.side() == Side::BUY);
    assert(order.offsetFlag() == Offset::OPEN);
    assert(order.price() == 15.82);
    assert(order.qty() == 2);
    assert(fixed(order.accountId(), 16) == "TEST-001");

    std::cout << "Java -> C++ SBE interop OK" << std::endl;
    return 0;
}
