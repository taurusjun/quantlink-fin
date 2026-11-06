/* Generated SBE (Simple Binary Encoding) message codec */
#ifndef _QUANTLINK_FIN_SBE_OFFSET_CXX_H_
#define _QUANTLINK_FIN_SBE_OFFSET_CXX_H_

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

class Offset
{
public:
    enum Value
    {
        OPEN = static_cast<std::uint8_t>(1),
        CLOSE = static_cast<std::uint8_t>(2),
        CLOSE_TODAY = static_cast<std::uint8_t>(3),
        CLOSE_YESTERDAY = static_cast<std::uint8_t>(4),
        NULL_VALUE = static_cast<std::uint8_t>(255)
    };

    static Offset::Value get(const std::uint8_t value)
    {
        switch (value)
        {
            case static_cast<std::uint8_t>(1): return OPEN;
            case static_cast<std::uint8_t>(2): return CLOSE;
            case static_cast<std::uint8_t>(3): return CLOSE_TODAY;
            case static_cast<std::uint8_t>(4): return CLOSE_YESTERDAY;
            case static_cast<std::uint8_t>(255): return NULL_VALUE;
        }

        throw std::runtime_error("unknown value for enum Offset [E103]");
    }

    static const char *c_str(const Offset::Value value)
    {
        switch (value)
        {
            case OPEN: return "OPEN";
            case CLOSE: return "CLOSE";
            case CLOSE_TODAY: return "CLOSE_TODAY";
            case CLOSE_YESTERDAY: return "CLOSE_YESTERDAY";
            case NULL_VALUE: return "NULL_VALUE";
        }

        throw std::runtime_error("unknown value for enum Offset [E103]:");
    }

    template<typename CharT, typename Traits>
    friend std::basic_ostream<CharT, Traits> & operator << (
        std::basic_ostream<CharT, Traits> &os, Offset::Value m)
    {
        return os << Offset::c_str(m);
    }
};

}

#endif
