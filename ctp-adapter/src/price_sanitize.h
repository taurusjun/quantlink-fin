#pragma once

#include <cmath>

namespace quantlink {

/**
 * CTP uses DBL_MAX for an empty price level. Passing it downstream turns every
 * spread/mid calculation into ~1.79e308 and makes the quote unusable, so the
 * adapter must replace it with 0 (meaning "no quote at this level") before the
 * tick reaches Aeron.
 *
 * 0 is also used for "no quote", so it is preserved.
 */
inline double sanitizeMarketPrice(double price) {
    if (!std::isfinite(price)) return 0.0;
    // 1e12 is far above any real futures/option price and far below DBL_MAX.
    if (price <= 0.0 || price >= 1.0e12) return 0.0;
    return price;
}

inline int sanitizeMarketQty(int qty) {
    return qty > 0 ? qty : 0;
}

}  // namespace quantlink
