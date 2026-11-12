/* Generated SBE (Simple Binary Encoding) message codec */
#ifndef _QUANTLINK_FIN_SBE_VENUESESSIONSTATE_CXX_H_
#define _QUANTLINK_FIN_SBE_VENUESESSIONSTATE_CXX_H_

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

class VenueSessionState
{
public:
    enum Value
    {
        STARTING = static_cast<std::uint8_t>(0),
        READY = static_cast<std::uint8_t>(1),
        REPLAYING = static_cast<std::uint8_t>(2),
        FENCED = static_cast<std::uint8_t>(3),
        LOST = static_cast<std::uint8_t>(4),
        NULL_VALUE = static_cast<std::uint8_t>(255)
    };

    static VenueSessionState::Value get(const std::uint8_t value)
    {
        switch (value)
        {
            case static_cast<std::uint8_t>(0): return STARTING;
            case static_cast<std::uint8_t>(1): return READY;
            case static_cast<std::uint8_t>(2): return REPLAYING;
            case static_cast<std::uint8_t>(3): return FENCED;
            case static_cast<std::uint8_t>(4): return LOST;
            case static_cast<std::uint8_t>(255): return NULL_VALUE;
        }

        throw std::runtime_error("unknown value for enum VenueSessionState [E103]");
    }

    static const char *c_str(const VenueSessionState::Value value)
    {
        switch (value)
        {
            case STARTING: return "STARTING";
            case READY: return "READY";
            case REPLAYING: return "REPLAYING";
            case FENCED: return "FENCED";
            case LOST: return "LOST";
            case NULL_VALUE: return "NULL_VALUE";
        }

        throw std::runtime_error("unknown value for enum VenueSessionState [E103]:");
    }

    template<typename CharT, typename Traits>
    friend std::basic_ostream<CharT, Traits> & operator << (
        std::basic_ostream<CharT, Traits> &os, VenueSessionState::Value m)
    {
        return os << VenueSessionState::c_str(m);
    }
};

}

#endif
