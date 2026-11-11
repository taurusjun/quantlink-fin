// Unit test for the CTP price sentinel sanitizer (no CTP SDK required).
// Build/run: tools/testing/ctp-price-test.sh
#include "price_sanitize.h"

#include <cassert>
#include <cmath>
#include <iostream>
#include <limits>

int main() {
    using quantlink::sanitizeMarketPrice;
    using quantlink::sanitizeMarketQty;

    // CTP's empty-level sentinel.
    assert(sanitizeMarketPrice(std::numeric_limits<double>::max()) == 0.0);
    assert(sanitizeMarketPrice(std::nan("")) == 0.0);
    assert(sanitizeMarketPrice(std::numeric_limits<double>::infinity()) == 0.0);
    assert(sanitizeMarketPrice(-1.0) == 0.0);
    assert(sanitizeMarketPrice(0.0) == 0.0);
    assert(sanitizeMarketPrice(1.0e13) == 0.0);

    // Real prices survive unchanged.
    assert(sanitizeMarketPrice(870.02) == 870.02);
    assert(sanitizeMarketPrice(0.0001) == 0.0001);

    assert(sanitizeMarketQty(-3) == 0);
    assert(sanitizeMarketQty(7) == 7);

    std::cout << "price sanitizer ok\n";
    return 0;
}
