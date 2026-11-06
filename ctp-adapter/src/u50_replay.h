#pragma once

#include "ctp_session.h"

#include <cstdlib>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

namespace qf {

/**
 * Minimal u50 CSV reader for the CTP Adapter. It mirrors the columns used by
 * the Java Replay Gateway: instrument, time, last, OI/volume, 5-level book,
 * tick size, upper/lower limit.
 */
class U50CsvReplay {
public:
    struct Stats {
        long rows{};
        long emitted{};
        long filtered{};
        long malformed{};
    };

    static std::vector<Tick> load(const std::string& path,
                                  const std::vector<std::string>& symbols = {},
                                  long limit = 0,
                                  Stats* stats = nullptr) {
        std::vector<Tick> ticks;
        std::ifstream in(path);
        if (!in) {
            throw std::runtime_error("cannot open replay file: " + path);
        }
        Stats local;
        std::string line;
        while (std::getline(in, line)) {
            if (line.empty()) {
                continue;
            }
            auto cols = split(line);
            if (!cols.empty() && cols[0] == "InstrumentID") {
                continue;
            }
            local.rows++;
            if (cols.size() < 38) {
                local.malformed++;
                continue;
            }
            if (!symbols.empty()) {
                bool match = false;
                for (const auto& symbol : symbols) {
                    if (symbol == cols[0]) {
                        match = true;
                        break;
                    }
                }
                if (!match) {
                    local.filtered++;
                    continue;
                }
            }
            try {
                Tick tick;
                tick.instrumentId = cols[0];
                tick.lastPrice = number(cols[4]);
                tick.openInterest = number(cols[6]);
                tick.volume = static_cast<int>(number(cols[7]));
                for (int i = 0; i < Tick::DEPTH; i++) {
                    tick.bidPrices[i] = number(cols[9 + i * 2]);
                    tick.bidQtys[i] = static_cast<int>(number(cols[9 + i * 2 + 1]));
                    tick.askPrices[i] = number(cols[19 + i * 2]);
                    tick.askQtys[i] = static_cast<int>(number(cols[19 + i * 2 + 1]));
                }
                tick.bidPrice = tick.bidPrices[0];
                tick.bidQty = tick.bidQtys[0];
                tick.askPrice = tick.askPrices[0];
                tick.askQty = tick.askQtys[0];
                tick.timestampNanos = local.rows;
                ticks.push_back(tick);
                local.emitted++;
                if (limit > 0 && local.emitted >= limit) {
                    break;
                }
            } catch (const std::exception&) {
                local.malformed++;
            }
        }
        if (stats != nullptr) {
            *stats = local;
        }
        return ticks;
    }

private:
    static std::vector<std::string> split(const std::string& line) {
        std::vector<std::string> out;
        std::size_t start = 0;
        while (start <= line.size()) {
            auto comma = line.find(',', start);
            if (comma == std::string::npos) {
                out.push_back(line.substr(start));
                break;
            }
            out.push_back(line.substr(start, comma - start));
            start = comma + 1;
        }
        return out;
    }

    static double number(const std::string& value) {
        if (value.empty()) {
            return 0;
        }
        return std::strtod(value.c_str(), nullptr);
    }
};

}  // namespace qf
