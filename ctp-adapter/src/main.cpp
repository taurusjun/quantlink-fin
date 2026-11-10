#include "ctp_config.h"
#include "ctp_session.h"
#include "sim_exchange.h"
#include "ctp_aeron_bridge.h"
#include "u50_replay.h"
#ifdef QF_WITH_CTP
#include "ctp_trader_session.h"
#endif

#include <chrono>
#include <iostream>
#include <memory>
#include <string>
#include <thread>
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
    bool placeOrderEnabled = false;
    bool skipMd = false;
    bool localCtpFeed = false;
    double orderPrice = 920.0;
    std::uint64_t cancelOrderId = 0;
    int streamSeconds = 0;
    std::string aeronDir;
    bool daemonMode = false;
    int mdStream = 1001;
    int orderStream = 2001;
    int updateStream = 2002;
    int tradeStream = 2003;
    int cancelStream = 2004;
    int positionStream = 2006;
    int accountStream = 2007;
    int orderSnapshotStream = 2008;
    int tradeSnapshotStream = 2009;
    int positionIntervalSeconds = 30;
    std::string agentId;
    std::string boundAccount;
    long expectedFencingToken = 0;
    std::string orderSide = "B";
    std::string offsetFlag = "OPEN";
    std::string replayPath;
    std::vector<std::string> instruments;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--config" && i + 1 < argc) {
            configPath = argv[++i];
        } else if (arg == "--simulate") {
            simulate = true;
        } else if (arg == "--order") {
            placeOrderEnabled = true;
        } else if (arg == "--no-md") {
            skipMd = true;
        } else if (arg == "--localctp-feed") {
            localCtpFeed = true;
        } else if (arg == "--price" && i + 1 < argc) {
            orderPrice = std::stod(argv[++i]);
        } else if (arg == "--cancel" && i + 1 < argc) {
            cancelOrderId = std::stoull(argv[++i]);
        } else if (arg == "--side" && i + 1 < argc) {
            orderSide = argv[++i];
        } else if (arg == "--offset" && i + 1 < argc) {
            offsetFlag = argv[++i];
        } else if (arg == "--stream" && i + 1 < argc) {
            streamSeconds = std::atoi(argv[++i]);
        } else if (arg == "--aeron-dir" && i + 1 < argc) {
            aeronDir = argv[++i];
        } else if (arg == "--md-stream" && i + 1 < argc) {
            mdStream = std::atoi(argv[++i]);
        } else if (arg == "--order-stream" && i + 1 < argc) {
            orderStream = std::atoi(argv[++i]);
        } else if (arg == "--update-stream" && i + 1 < argc) {
            updateStream = std::atoi(argv[++i]);
        } else if (arg == "--trade-stream" && i + 1 < argc) {
            tradeStream = std::atoi(argv[++i]);
        } else if (arg == "--cancel-stream" && i + 1 < argc) {
            cancelStream = std::atoi(argv[++i]);
        } else if (arg == "--position-stream" && i + 1 < argc) {
            positionStream = std::atoi(argv[++i]);
        } else if (arg == "--account-stream" && i + 1 < argc) {
            accountStream = std::atoi(argv[++i]);
        } else if (arg == "--order-snapshot-stream" && i + 1 < argc) {
            orderSnapshotStream = std::atoi(argv[++i]);
        } else if (arg == "--trade-snapshot-stream" && i + 1 < argc) {
            tradeSnapshotStream = std::atoi(argv[++i]);
        } else if (arg == "--position-interval" && i + 1 < argc) {
            positionIntervalSeconds = std::atoi(argv[++i]);
        } else if (arg == "--agent-id" && i + 1 < argc) {
            agentId = argv[++i];
        } else if (arg == "--account" && i + 1 < argc) {
            boundAccount = argv[++i];
        } else if (arg == "--fencing-token" && i + 1 < argc) {
            expectedFencingToken = std::stol(argv[++i]);
        } else if (arg == "--daemon") {
            daemonMode = true;
        } else if (arg == "--instrument" && i + 1 < argc) {
            instruments.push_back(argv[++i]);
        } else if (arg == "--replay" && i + 1 < argc) {
            replayPath = argv[++i];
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
            qf::SimExchangeConfig simConfig;
            simConfig.seed = 42;
            simConfig.jitterTicks = 0.5;
            simConfig.latencyP50Ms = 2;
            simConfig.latencyP99Ms = 15;
            auto simulated = std::make_unique<qf::SimulatedExchangeSession>(simConfig);
            simulated->setReportHandler([](const qf::OrderReport& report) {
                std::cout << "[ctp] async report " << report.clientOrderId << " "
                          << report.status << " filled=" << report.filledQty
                          << " remaining=" << report.remainingQty << "\n";
            });
            session = std::move(simulated);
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
        if (!skipMd) {
            if (!session->subscribe(instruments)) {
                std::cerr << "[ctp] subscribe failed\n";
                return 5;
            }
            std::cout << "[ctp] subscribed " << instruments.size() << " instruments\n";
        } else {
            std::cout << "[ctp] MD disabled (--no-md)\n";
        }
        if (localCtpFeed) {
#ifdef QF_WITH_CTP
            auto* live = dynamic_cast<qf::CtpLiveSession*>(session.get());
            if (live != nullptr) {
                live->feedSnapshot(instruments.front(), orderPrice - 0.02, orderPrice,
                    orderPrice - 0.01, 100, 100);
                std::cout << "[ctp] LocalCTP snapshot fed: " << instruments.front() << "\n";
            }
#endif
        }
        std::vector<qf::Tick> replayTicks;
        if (!skipMd && simulate && !replayPath.empty()) {
            qf::U50CsvReplay::Stats stats;
            replayTicks = qf::U50CsvReplay::load(replayPath, instruments, 1000, &stats);
            std::cout << "[ctp] replay rows=" << stats.rows << " emitted=" << stats.emitted
                      << " malformed=" << stats.malformed << "\n";
            for (const auto& tick : replayTicks) {
                session->feedTick(tick);
            }
        } else if (!skipMd && simulate) {
            for (const auto& instrument : instruments) {
                qf::Tick tick;
                tick.instrumentId = instrument;
                tick.bidPrice = 918.40;
                tick.bidQty = 100;
                tick.askPrice = 918.42;
                tick.askQty = 100;
                tick.lastPrice = 918.41;
                tick.volume = 1000;
                tick.timestampNanos = 1;
                session->feedTick(tick);
            }
        }

        if (placeOrderEnabled) {
            qf::OrderRequest order;
            order.clientOrderId = 1;
            order.instrumentId = instruments.front();
            order.side = (orderSide == "S" || orderSide == "SELL") ? qf::Side::SELL : qf::Side::BUY;
            order.offsetFlag = offsetFlag;
            order.price = replayTicks.empty() ? orderPrice : replayTicks.front().askPrice + 100.0;
            order.qty = 1;
            if (order.instrumentId.rfind("sc", 0) == 0) {
                order.exchangeId = "INE";
            } else if (order.instrumentId.rfind("au", 0) == 0
                || order.instrumentId.rfind("ag", 0) == 0) {
                order.exchangeId = "SHFE";
            } else if (order.instrumentId.rfind("ad", 0) == 0) {
                order.exchangeId = "DCE";
            }
            const auto report = session->placeOrder(order);
            std::cout << "[ctp] order " << report.clientOrderId << " " << report.instrumentId
                      << " status=" << report.status << " filled=" << report.filledQty
                      << " avg=" << report.avgPrice << "\n";
            if (simulate) {
                for (int i = 0; i < 100; i++) {
                    session->poll();
                    std::this_thread::sleep_for(std::chrono::milliseconds(2));
                }
            } else {
                std::this_thread::sleep_for(std::chrono::milliseconds(500));
            }
            if (cancelOrderId != 0) {
                const auto cancelReport = session->cancelOrder(cancelOrderId);
                std::cout << "[ctp] cancel " << cancelOrderId << " status="
                          << cancelReport.status << " remaining=" << cancelReport.remainingQty << "\n";
                std::this_thread::sleep_for(std::chrono::seconds(2));
            }
        } else {
            std::cout << "[ctp] read-only: no order sent (add --order to send)\n";
        }

        std::unique_ptr<qf::CtpAeronBridge> bridge;
        if (!aeronDir.empty()) {
            bridge = std::make_unique<qf::CtpAeronBridge>(aeronDir, *session,
                mdStream, orderStream, updateStream, tradeStream, cancelStream,
                agentId, boundAccount, expectedFencingToken, positionStream, accountStream,
                orderSnapshotStream, tradeSnapshotStream);
            if (!skipMd && !instruments.empty()) {
                // Seed the control plane with the venue's last depth snapshot after
                // a restart/close; live OnRtnDepthMarketData updates follow.
                session->queryDepthMarketData(instruments);
            }
            if (!boundAccount.empty()) {
                bridge->publishPositions(boundAccount, session->queryPositions());
                bridge->publishAccount(boundAccount, session->queryAccount());
                bridge->publishOrderSnapshot(boundAccount, session->queryOrders(), qf::epochNanos());
                bridge->publishTradeSnapshot(boundAccount, session->queryTrades(), qf::epochNanos());
            }
        }
        if (streamSeconds > 0 || daemonMode) {
            const long iterations = daemonMode ? 1L << 60 : streamSeconds * 10L;
            std::cout << "[ctp] streaming" << (daemonMode ? " daemon" : "") << "\n";
            for (long i = 0; i < iterations; i++) {
                if (bridge) bridge->poll();
                session->poll();
                if (bridge && !boundAccount.empty() && positionIntervalSeconds > 0
                    && i > 0 && i % (positionIntervalSeconds * 10L) == 0) {
                    bridge->publishPositions(boundAccount, session->queryPositions());
                    bridge->publishAccount(boundAccount, session->queryAccount());
                    bridge->publishOrderSnapshot(boundAccount, session->queryOrders(), qf::epochNanos());
                    bridge->publishTradeSnapshot(boundAccount, session->queryTrades(), qf::epochNanos());
                }
                std::this_thread::sleep_for(std::chrono::milliseconds(100));
            }
        }

        const auto account = session->queryAccount();
        std::cout << "[ctp] account balance=" << account.balance
                  << " available=" << account.available << "\n";
        for (const auto& position : session->queryPositions()) {
            std::cout << "[ctp] position " << position.instrumentId
                      << " long=" << position.longQty
                      << " short=" << position.shortQty << "\n";
        }

        if (bridge) bridge->close();
        session->logout();
        return 0;
    } catch (const std::exception& ex) {
        std::cerr << "[ctp] error: " << ex.what() << "\n";
        return 1;
    }
}
