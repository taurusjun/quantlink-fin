/* Generated SBE (Simple Binary Encoding) message codec */
#ifndef _QUANTLINK_FIN_SBE_CALLPUT_CXX_H_
#define _QUANTLINK_FIN_SBE_CALLPUT_CXX_H_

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

class CallPut
{
public:
    enum Value
    {
        CALL = static_cast<char>(67),
        PUT = static_cast<char>(80),
        NULL_VALUE = static_cast<char>(0)
    };

    static CallPut::Value get(const char value)
    {
        switch (value)
        {
            case static_cast<char>(67): return CALL;
            case static_cast<char>(80): return PUT;
            case static_cast<char>(0): return NULL_VALUE;
        }

        throw std::runtime_error("unknown value for enum CallPut [E103]");
    }

    static const char *c_str(const CallPut::Value value)
    {
        switch (value)
        {
            case CALL: return "CALL";
            case PUT: return "PUT";
            case NULL_VALUE: return "NULL_VALUE";
        }

        throw std::runtime_error("unknown value for enum CallPut [E103]:");
    }

    template<typename CharT, typename Traits>
    friend std::basic_ostream<CharT, Traits> & operator << (
        std::basic_ostream<CharT, Traits> &os, CallPut::Value m)
    {
        return os << CallPut::c_str(m);
    }
};

}

#endif
