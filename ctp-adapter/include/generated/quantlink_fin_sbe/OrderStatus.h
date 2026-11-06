/* Generated SBE (Simple Binary Encoding) message codec */
#ifndef _QUANTLINK_FIN_SBE_ORDERSTATUS_CXX_H_
#define _QUANTLINK_FIN_SBE_ORDERSTATUS_CXX_H_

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

class OrderStatus
{
public:
    enum Value
    {
        NEW = static_cast<std::uint8_t>(1),
        ACK = static_cast<std::uint8_t>(2),
        PARTIAL = static_cast<std::uint8_t>(3),
        FILLED = static_cast<std::uint8_t>(4),
        CANCELED = static_cast<std::uint8_t>(5),
        REJECTED = static_cast<std::uint8_t>(6),
        NULL_VALUE = static_cast<std::uint8_t>(255)
    };

    static OrderStatus::Value get(const std::uint8_t value)
    {
        switch (value)
        {
            case static_cast<std::uint8_t>(1): return NEW;
            case static_cast<std::uint8_t>(2): return ACK;
            case static_cast<std::uint8_t>(3): return PARTIAL;
            case static_cast<std::uint8_t>(4): return FILLED;
            case static_cast<std::uint8_t>(5): return CANCELED;
            case static_cast<std::uint8_t>(6): return REJECTED;
            case static_cast<std::uint8_t>(255): return NULL_VALUE;
        }

        throw std::runtime_error("unknown value for enum OrderStatus [E103]");
    }

    static const char *c_str(const OrderStatus::Value value)
    {
        switch (value)
        {
            case NEW: return "NEW";
            case ACK: return "ACK";
            case PARTIAL: return "PARTIAL";
            case FILLED: return "FILLED";
            case CANCELED: return "CANCELED";
            case REJECTED: return "REJECTED";
            case NULL_VALUE: return "NULL_VALUE";
        }

        throw std::runtime_error("unknown value for enum OrderStatus [E103]:");
    }

    template<typename CharT, typename Traits>
    friend std::basic_ostream<CharT, Traits> & operator << (
        std::basic_ostream<CharT, Traits> &os, OrderStatus::Value m)
    {
        return os << OrderStatus::c_str(m);
    }
};

}

#endif
