/* Generated SBE (Simple Binary Encoding) message codec */
#ifndef _QUANTLINK_FIN_SBE_MARKSOURCE_CXX_H_
#define _QUANTLINK_FIN_SBE_MARKSOURCE_CXX_H_

#if !defined(__STDC_LIMIT_MACROS)
#  define __STDC_LIMIT_MACROS 1
#endif

#include <cstdint>
#include <iomanip>
#include <limits>
#include <ostream>
#include <stdexcept>
#include <sstream>
#include <string>

#define SBE_NULLVALUE_INT8 (std::numeric_limits<std::int8_t>::min)()
#define SBE_NULLVALUE_INT16 (std::numeric_limits<std::int16_t>::min)()
#define SBE_NULLVALUE_INT32 (std::numeric_limits<std::int32_t>::min)()
#define SBE_NULLVALUE_INT64 (std::numeric_limits<std::int64_t>::min)()
#define SBE_NULLVALUE_UINT8 (std::numeric_limits<std::uint8_t>::max)()
#define SBE_NULLVALUE_UINT16 (std::numeric_limits<std::uint16_t>::max)()
#define SBE_NULLVALUE_UINT32 (std::numeric_limits<std::uint32_t>::max)()
#define SBE_NULLVALUE_UINT64 (std::numeric_limits<std::uint64_t>::max)()

namespace quantlink_fin_sbe {

class MarkSource
{
public:
    enum Value
    {
        NONE = static_cast<std::uint8_t>(0),
        LAST = static_cast<std::uint8_t>(1),
        SETTLEMENT = static_cast<std::uint8_t>(2),
        SCOPED_TICK = static_cast<std::uint8_t>(3),
        INSTANT_CURVE = static_cast<std::uint8_t>(4),
        INSTANT_CURVE_AND_MID = static_cast<std::uint8_t>(5),
        NULL_VALUE = static_cast<std::uint8_t>(255)
    };

    static MarkSource::Value get(const std::uint8_t value)
    {
        switch (value)
        {
            case static_cast<std::uint8_t>(0): return NONE;
            case static_cast<std::uint8_t>(1): return LAST;
            case static_cast<std::uint8_t>(2): return SETTLEMENT;
            case static_cast<std::uint8_t>(3): return SCOPED_TICK;
            case static_cast<std::uint8_t>(4): return INSTANT_CURVE;
            case static_cast<std::uint8_t>(5): return INSTANT_CURVE_AND_MID;
            case static_cast<std::uint8_t>(255): return NULL_VALUE;
        }

        throw std::runtime_error("unknown value for enum MarkSource [E103]");
    }

    static const char *c_str(const MarkSource::Value value)
    {
        switch (value)
        {
            case NONE: return "NONE";
            case LAST: return "LAST";
            case SETTLEMENT: return "SETTLEMENT";
            case SCOPED_TICK: return "SCOPED_TICK";
            case INSTANT_CURVE: return "INSTANT_CURVE";
            case INSTANT_CURVE_AND_MID: return "INSTANT_CURVE_AND_MID";
            case NULL_VALUE: return "NULL_VALUE";
        }

        throw std::runtime_error("unknown value for enum MarkSource [E103]:");
    }

    template<typename CharT, typename Traits>
    friend std::basic_ostream<CharT, Traits> & operator << (
        std::basic_ostream<CharT, Traits> &os, MarkSource::Value m)
    {
        return os << MarkSource::c_str(m);
    }
};

}

#endif
