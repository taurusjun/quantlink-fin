#include "ctp_config.h"
#include "ctp_session.h"
#ifdef QF_WITH_CTP
#include "ctp_trader_session.h"
#endif

#include <iostream>
#include <memory>
#include <string>
#include <vector>

namespace {

void usage() {
    std::cout << "usage: qf-ctp-adapter --config <ors_server.cfg> [--simulate] "
                 "[--instrument au2612] [--instrument ag2612]\n";
}

}  // namespace

int main(int argc, char** argv) {
    std::string configPath;
    bool simulate = false;
    std::vector<std::string> instruments;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--config" && i + 1 < argc) {
            configPath = argv[++i];
        } else if (arg == "--simulate") {
            simulate = true;
        } else if (arg == "--instrument" && i + 1 < argc) {
            instruments.push_back(argv[++i]);
        } else if (arg == "--help" || arg == "-h") {
            usage();
            return 0;
        } else {
            std::cerr << "unknown argument: " << arg << "\n";
            usage();
            return 2;
        }
    }

    if (configPath.empty()) {
        std::cerr << "--config is required\n";
        usage();
        return 2;
    }

    try {
        qf::CtpConfig config = qf::CtpConfig::load(configPath);
        std::cout << "[ctp] config loaded: " << config.summary() << "\n";

        std::unique_ptr<qf::CtpSession> session;
        if (simulate) {
            session = std::make_unique<qf::SimCtpSession>();
            std::cout << "[ctp] mode=simulation (non-trading hours)\n";
        } else {
#ifdef QF_WITH_CTP
            session = std::make_unique<qf::CtpLiveSession>(config);
            std::cout << "[ctp] mode=live CTP\n";
#else
            std::cerr << "[ctp] live CTP is not built in this binary. "
                         "Build on Linux with the CTP SDK, or pass --simulate.\n";
            return 3;
#endif
        }

        if (!session->login()) {
            std::cerr << "[ctp] login failed\n";
            return 4;
        }
        std::cout << "[ctp] login ok, state=" << static_cast<int>(session->state()) << "\n";

        if (instruments.empty()) {
            instruments = {"au2612", "ag2612"};
        }
        if (!session->subscribe(instruments)) {
            std::cerr << "[ctp] subscribe failed\n";
            return 5;
        }
        std::cout << "[ctp] subscribed " << instruments.size() << " instruments\n";

        qf::OrderRequest order;
        order.clientOrderId = 1;
        order.instrumentId = instruments.front();
        order.side = qf::Side::BUY;
        order.price = 918.42;
        order.qty = 1;
        const auto report = session->placeOrder(order);
        std::cout << "[ctp] order " << report.clientOrderId << " " << report.instrumentId
                  << " status=" << report.status << " filled=" << report.filledQty
                  << " avg=" << report.avgPrice << "\n";

        const auto account = session->queryAccount();
        std::cout << "[ctp] account balance=" << account.balance
                  << " available=" << account.available << "\n";
        for (const auto& position : session->queryPositions()) {
            std::cout << "[ctp] position " << position.instrumentId
                      << " long=" << position.longQty
                      << " short=" << position.shortQty << "\n";
        }

        session->logout();
        return 0;
    } catch (const std::exception& ex) {
        std::cerr << "[ctp] error: " << ex.what() << "\n";
        return 1;
    }
}
