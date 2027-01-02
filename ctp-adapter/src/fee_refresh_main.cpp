#include "ctp_config.h"
#include "ctp_log.h"
#include "ctp_trader_session.h"

#include <filesystem>
#include <fstream>
#include <iostream>
#include <string>
#include <vector>

namespace {

void usage() {
    std::cout << "usage: qf-fee-refresh --config <ors_server.cfg> "
                 "--out <fee.csv> [--margin-out <margin.csv>] "
                 "[--instrument au2612]...\n";
}

std::string csvField(const std::string& value) {
    if (value.find_first_of(",\"\n") == std::string::npos) return value;
    std::string escaped = "\"";
    for (char c : value) {
        if (c == '"') escaped += '"';
        escaped += c;
    }
    escaped += '"';
    return escaped;
}

}  // namespace

int main(int argc, char** argv) {
    qf::log::init("ctp-fee-refresh");
    std::string configPath;
    std::string feeOut;
    std::string marginOut;
    std::vector<std::string> instruments;
    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--config" && i + 1 < argc) {
            configPath = argv[++i];
        } else if (arg == "--out" && i + 1 < argc) {
            feeOut = argv[++i];
        } else if (arg == "--margin-out" && i + 1 < argc) {
            marginOut = argv[++i];
        } else if (arg == "--instrument" && i + 1 < argc) {
            instruments.push_back(argv[++i]);
        } else if (arg == "--timeout" && i + 1 < argc) {
            ++i;  // CTP queries already have bounded waits.
        } else if (arg == "--help" || arg == "-h") {
            usage();
            return 0;
        } else {
            qf::log::error("ctp.system.invalid_argument", {
                {"message", "unknown argument"}, {"argument", arg}});
            usage();
            return 2;
        }
    }
    if (configPath.empty() || feeOut.empty()) {
        usage();
        return 2;
    }
    if (instruments.empty()) {
        instruments = {"au2612", "ag2612", "ag2706"};
    }

    try {
        std::filesystem::create_directories("./ctp_flow/fee_refresh");
        auto config = qf::CtpConfig::load(configPath);
        qf::CtpLiveSession session(std::move(config));
        if (!session.login()) {
            qf::log::error("ctp.session.login_failed",
                {{"message", "CTP login failed"}});
            return 1;
        }
        const auto fees = session.queryFeeRates(instruments);
        const auto margins = session.queryMarginRates(instruments);

        std::ofstream feeFile(feeOut, std::ios::trunc);
        feeFile << "instrument,exchange,fee_money_open,fee_money_close,"
                   "fee_money_close_today,fee_volume_open,fee_volume_close,"
                   "fee_volume_close_today,multiplier,prevSettle\n";
        for (const auto& fee : fees) {
            feeFile << csvField(fee.instrumentId) << ','
                    << csvField(fee.exchangeId) << ','
                    << fee.openRatioByMoney << ','
                    << fee.closeRatioByMoney << ','
                    << fee.closeTodayRatioByMoney << ','
                    << fee.openRatioByVolume << ','
                    << fee.closeRatioByVolume << ','
                    << fee.closeTodayRatioByVolume << ",1,0\n";
        }

        if (!marginOut.empty()) {
            std::ofstream marginFile(marginOut, std::ios::trunc);
            marginFile << "instrument,exchange,hedge_flag,"
                          "long_margin_ratio_by_money,long_margin_ratio_by_volume,"
                          "short_margin_ratio_by_money,short_margin_ratio_by_volume,"
                          "is_relative\n";
            for (const auto& margin : margins) {
                marginFile << csvField(margin.instrumentId) << ','
                           << csvField(margin.exchangeId) << ','
                           << csvField(margin.hedgeFlag) << ','
                           << margin.longMarginRatioByMoney << ','
                           << margin.longMarginRatioByVolume << ','
                           << margin.shortMarginRatioByMoney << ','
                           << margin.shortMarginRatioByVolume << ','
                           << (margin.isRelative ? "true" : "false") << '\n';
            }
        }
        session.logout();
        qf::log::info("ctp.system.fee_refresh", {
            {"message", "fee refresh completed"},
            {"fees", fees.size()},
            {"margins", margins.size()}});
        return fees.empty() ? 1 : 0;
    } catch (const std::exception& ex) {
        qf::log::error("ctp.system.fee_refresh_failed", {
            {"message", "fee refresh failed"}, {"error", ex.what()}});
        return 1;
    }
}
