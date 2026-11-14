#include "ctp_config.h"
#include "ctp_session.h"
#include "sim_exchange.h"
#include "ctp_aeron_bridge.h"
#include "u50_replay.h"
#ifdef QF_WITH_CTP
#include "ctp_trader_session.h"
#endif

#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <memory>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

namespace {

void writeHealthFile(const std::string& path, bool loggedIn, const std::string& account,
                     const std::string& lastAccountQuery, const std::string& lastPositionQuery) {
    if (path.empty()) return;
    try {
        std::filesystem::create_directories(std::filesystem::path(path).parent_path());
        std::ofstream out(path, std::ios::trunc);
        std::time_t now = std::time(nullptr);
        char stamp[32];
        std::strftime(stamp, sizeof(stamp), "%Y-%m-%dT%H:%M:%S%z", std::localtime(&now));
        out << "loggedIn=" << (loggedIn ? "true" : "false") << "\n"
            << "account=" << account << "\n"
            << "updatedAt=" << stamp << "\n"
            << "lastAccountQuery=" << lastAccountQuery << "\n"
            << "lastPositionQuery=" << lastPositionQuery << "\n";
    } catch (...) {
        // Health reporting must never break trading.
    }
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

std::string hedgeFlagName(const std::string& flag) {
    if (flag == "1") return "SPECULATION";
    if (flag == "2") return "ARBITRAGE";
    if (flag == "3") return "HEDGE";
    if (flag == "5") return "MARKET_MAKER";
    if (flag == "6") return "SPEC_HEDGE";
    if (flag == "7") return "HEDGE_SPEC";
    return flag.empty() ? "SPECULATION" : flag;
}

bool containsTime(const std::string& times, const std::string& hhmm) {
    std::size_t start = 0;
    while (start <= times.size()) {
        std::size_t end = times.find(',', start);
        std::string item = times.substr(start, end == std::string::npos
            ? std::string::npos : end - start);
        while (!item.empty() && item.front() == ' ') item.erase(item.begin());
        while (!item.empty() && item.back() == ' ') item.pop_back();
        if (item == hhmm) return true;
        if (end == std::string::npos) break;
        start = end + 1;
    }
    return false;
}

void usage() {
    std::cout << "usage: qf-ctp-adapter --config <ors_server.cfg> [--simulate] "
                 "[--instrument au2612] [--instrument ag2612] "
                 "[--venue-id SIMNOW] [--md-stream 1100] [--session-stream 4100] [--ors-id ...]\n";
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
    int sessionStream = 4100;
    std::string orsId;
    std::string venueId;
    std::string environment = "SHADOW";
    std::string mdChannel = "aeron:ipc";
    std::string orderChannel = "aeron:ipc";
    std::string cancelChannel = "aeron:ipc";
    std::string updateChannel = "aeron:ipc";
    std::string tradeChannel = "aeron:ipc";
    std::string positionChannel = "aeron:ipc";
    std::string accountChannel = "aeron:ipc";
    std::string orderSnapshotChannel = "aeron:ipc";
    std::string tradeSnapshotChannel = "aeron:ipc";
    int positionIntervalSeconds = 30;
    int mdQueryIntervalSeconds = 10;
    std::string feeOutputDir = "/var/lib/quantlink-fin/fee";
    std::string feeRefreshTimes = "15:05,02:35";
    bool feeRefreshNow = false;
    std::string agentId;
    std::string boundAccount;
    std::string healthFile;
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
        } else if (arg == "--venue-id" && i + 1 < argc) {
            venueId = argv[++i];
        } else if (arg == "--environment" && i + 1 < argc) {
            environment = argv[++i];
        } else if (arg == "--md-channel" && i + 1 < argc) {
            mdChannel = argv[++i];
        } else if (arg == "--order-channel" && i + 1 < argc) {
            orderChannel = argv[++i];
        } else if (arg == "--cancel-channel" && i + 1 < argc) {
            cancelChannel = argv[++i];
        } else if (arg == "--update-channel" && i + 1 < argc) {
            updateChannel = argv[++i];
        } else if (arg == "--trade-channel" && i + 1 < argc) {
            tradeChannel = argv[++i];
        } else if (arg == "--position-channel" && i + 1 < argc) {
            positionChannel = argv[++i];
        } else if (arg == "--account-channel" && i + 1 < argc) {
            accountChannel = argv[++i];
        } else if (arg == "--order-snapshot-channel" && i + 1 < argc) {
            orderSnapshotChannel = argv[++i];
        } else if (arg == "--trade-snapshot-channel" && i + 1 < argc) {
            tradeSnapshotChannel = argv[++i];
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
        } else if (arg == "--session-stream" && i + 1 < argc) {
            sessionStream = std::atoi(argv[++i]);
        } else if (arg == "--ors-id" && i + 1 < argc) {
            orsId = argv[++i];
        } else if (arg == "--position-interval" && i + 1 < argc) {
            positionIntervalSeconds = std::atoi(argv[++i]);
        } else if (arg == "--md-query-interval" && i + 1 < argc) {
            mdQueryIntervalSeconds = std::atoi(argv[++i]);
        } else if (arg == "--fee-dir" && i + 1 < argc) {
            feeOutputDir = argv[++i];
        } else if (arg == "--fee-refresh-times" && i + 1 < argc) {
            feeRefreshTimes = argv[++i];
        } else if (arg == "--fee-refresh-now") {
            feeRefreshNow = true;
        } else if (arg == "--agent-id" && i + 1 < argc) {
            agentId = argv[++i];
        } else if (arg == "--account" && i + 1 < argc) {
            boundAccount = argv[++i];
        } else if (arg == "--health-file" && i + 1 < argc) {
            healthFile = argv[++i];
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
    if (const char* feeDirEnv = std::getenv("QF_FEE_OUTPUT_DIR")) {
        if (*feeDirEnv != '\0') feeOutputDir = feeDirEnv;
    }

    // Keep both owners outside the try block so the exception path can stop
    // CTP callbacks before closing Aeron native resources.
    std::unique_ptr<qf::CtpSession> session;
    std::unique_ptr<qf::CtpAeronBridge> bridge;
    auto shutdown = [&]() {
        if (session) session->logout();
        if (bridge) bridge->close();
    };

    try {
        qf::CtpConfig config = qf::CtpConfig::load(configPath);
        std::cout << "[ctp] config loaded: " << config.summary() << "\n";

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

        if (healthFile.empty()) {
            healthFile = "/var/lib/quantlink-fin/health/ors-" + boundAccount + ".health";
        }
        writeHealthFile(healthFile, false, boundAccount, "", "");
        if (!session->login()) {
            std::cerr << "[ctp] login failed\n";
            writeHealthFile(healthFile, false, boundAccount, "", "");
            return 4;
        }
        writeHealthFile(healthFile, true, boundAccount, "", "");
        std::cout << "[ctp] login ok, state=" << static_cast<int>(session->state()) << "\n";

        if (instruments.empty()) {
            instruments = {"au2612", "ag2612"};
        }
        if (!skipMd) {
            if (!session->subscribe(instruments)) {
                // Keep the trader/bridge process alive. The MD front can be
                // rate-limited or still draining a previous session; the main
                // loop retries its own MD session every 10 seconds.
                std::cerr << "[ctp] market-data subscribe failed; will retry\n";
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

        if (!aeronDir.empty()) {
            bridge = std::make_unique<qf::CtpAeronBridge>(aeronDir, *session,
                mdStream, orderStream, updateStream, tradeStream, cancelStream,
                agentId, boundAccount, expectedFencingToken, positionStream, accountStream,
                orderSnapshotStream, tradeSnapshotStream,
                venueId, environment,
                mdChannel, orderChannel, cancelChannel, updateChannel, tradeChannel,
                positionChannel, accountChannel, orderSnapshotChannel, tradeSnapshotChannel,
                sessionStream, "aeron:ipc", orsId);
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
        std::string lastAccountQueryAt;
        std::string lastPositionQueryAt;
        if (streamSeconds > 0 || daemonMode) {
            const long iterations = daemonMode ? 1L << 60 : streamSeconds * 10L;
            std::cout << "[ctp] streaming" << (daemonMode ? " daemon" : "") << "\n";
            const char* scheduleEnv = std::getenv("QF_QUERY_SCHEDULE_FILE");
            std::string scheduleFile = scheduleEnv == nullptr
                ? "/var/lib/quantlink-fin/ctp-query-schedule.conf" : scheduleEnv;
            bool queryEnabled = true;
            std::string dayClose = "15:00";
            std::string nightClose = "02:30";
            std::string lastTrigger;
            std::string lastFeeTrigger;
            auto loadSchedule = [&]() {
                std::ifstream input(scheduleFile);
                if (!input) return;
                std::string line;
                while (std::getline(input, line)) {
                    auto pos = line.find('=');
                    if (pos == std::string::npos) continue;
                    std::string key = line.substr(0, pos);
                    std::string value = line.substr(pos + 1);
                    if (key == "enabled") queryEnabled = value != "false" && value != "0";
                    if (key == "dayClose") dayClose = value;
                    if (key == "nightClose") nightClose = value;
                    if (key == "feeRefreshTimes") feeRefreshTimes = value;
                }
            };
            auto publishQuery = [&]() {
                if (!bridge || boundAccount.empty()) return;
                std::cerr << "[ctp] publishQuery account=" << boundAccount << std::endl;
                std::time_t now = std::time(nullptr);
                char stamp[32];
                std::strftime(stamp, sizeof(stamp), "%Y-%m-%dT%H:%M:%S%z", std::localtime(&now));
                lastPositionQueryAt = stamp;
                lastAccountQueryAt = stamp;
                // Publish account first. A slow/failed position/order query must
                // not prevent the equity snapshot that gates risk acceptance.
                try {
                    const auto account = session->queryAccount();
                    std::cerr << "[ctp] account snapshot account=" << boundAccount
                              << " balance=" << account.balance << std::endl;
                    bridge->publishAccount(boundAccount, account);
                } catch (const std::exception& ex) {
                    std::cerr << "[ctp] account query failed: " << ex.what() << "\n";
                }
                try {
                    bridge->publishPositions(boundAccount, session->queryPositions());
                } catch (const std::exception& ex) {
                    std::cerr << "[ctp] position query failed: " << ex.what() << "\n";
                }
                try {
                    bridge->publishOrderSnapshot(boundAccount, session->queryOrders(), qf::epochNanos());
                } catch (const std::exception& ex) {
                    std::cerr << "[ctp] order query failed: " << ex.what() << "\n";
                }
                try {
                    bridge->publishTradeSnapshot(boundAccount, session->queryTrades(), qf::epochNanos());
                } catch (const std::exception& ex) {
                    std::cerr << "[ctp] trade query failed: " << ex.what() << "\n";
                }
            };
            // The CTP adapter is the only process holding the live login. At
            // fee-refresh time it writes authoritative snapshots for the
            // management plane; no second CTP login is ever created.
            auto refreshFees = [&]() {
                if (boundAccount.empty() || instruments.empty()) return;
                try {
                    std::filesystem::create_directories(feeOutputDir);
                    const auto fees = session->queryFeeRates(instruments);
                    const auto margins = session->queryMarginRates(instruments);
                    if (fees.empty() && margins.empty()) {
                        std::cerr << "[ctp] fee refresh returned no rows\n";
                        return;
                    }
                    auto writeAtomic = [&](const std::string& suffix,
                                           const std::string& header,
                                           const auto& rows,
                                           auto writeRow) {
                        std::filesystem::path out =
                            std::filesystem::path(feeOutputDir) / (boundAccount + suffix);
                        std::filesystem::path tmp = out;
                        tmp += ".tmp";
                        std::ofstream file(tmp, std::ios::trunc);
                        file << header;
                        for (const auto& row : rows) writeRow(file, row);
                        file.flush();
                        file.close();
                        if (!file) {
                            std::cerr << "[ctp] fee refresh write failed " << tmp << "\n";
                            return false;
                        }
                        std::error_code ec;
                        std::filesystem::rename(tmp, out, ec);
                        if (ec) {
                            std::cerr << "[ctp] fee refresh rename failed " << out
                                      << ": " << ec.message() << "\n";
                            return false;
                        }
                        return true;
                    };
                    if (!fees.empty()) {
                        writeAtomic("-fees.csv",
                            "instrument,exchange,fee_money_open,fee_money_close,"
                            "fee_money_close_today,fee_volume_open,fee_volume_close,"
                            "fee_volume_close_today,multiplier,prevSettle\n",
                            fees, [](std::ofstream& out, const qf::FeeRateSnapshot& fee) {
                                out << csvField(fee.instrumentId) << ','
                                    << csvField(fee.exchangeId) << ','
                                    << fee.openRatioByMoney << ','
                                    << fee.closeRatioByMoney << ','
                                    << fee.closeTodayRatioByMoney << ','
                                    << fee.openRatioByVolume << ','
                                    << fee.closeRatioByVolume << ','
                                    << fee.closeTodayRatioByVolume << ",1,0\n";
                            });
                    }
                    if (!margins.empty()) {
                        writeAtomic("-margins.csv",
                            "instrument,exchange,hedge_flag,"
                            "long_margin_ratio_by_money,long_margin_ratio_by_volume,"
                            "short_margin_ratio_by_money,short_margin_ratio_by_volume,"
                            "is_relative\n",
                            margins, [](std::ofstream& out, const qf::MarginRateSnapshot& margin) {
                                out << csvField(margin.instrumentId) << ','
                                    << csvField(margin.exchangeId) << ','
                                    << csvField(hedgeFlagName(margin.hedgeFlag)) << ','
                                    << margin.longMarginRatioByMoney << ','
                                    << margin.longMarginRatioByVolume << ','
                                    << margin.shortMarginRatioByMoney << ','
                                    << margin.shortMarginRatioByVolume << ','
                                    << (margin.isRelative ? "true" : "false") << '\n';
                            });
                    }
                    std::cout << "[ctp] fee refresh account=" << boundAccount
                              << " fees=" << fees.size()
                              << " margins=" << margins.size() << std::endl;
                } catch (const std::exception& ex) {
                    std::cerr << "[ctp] fee refresh failed: " << ex.what() << "\n";
                }
            };
            loadSchedule();
            auto nextMdQuery = std::chrono::steady_clock::now()
                + std::chrono::seconds(std::max(1, mdQueryIntervalSeconds));
            for (long i = 0; i < iterations; i++) {
                if (bridge && bridge->fatal()) {
                    std::cerr << "[ctp] Aeron media driver unavailable; stopping adapter\n";
                    break;
                }
                if (bridge) bridge->poll();
                session->poll();
                if (!skipMd && i % 100 == 0 && !session->ensureMarketData()) {
                    std::cerr << "[ctp] market-data reconnect failed\n";
                }
                if (!skipMd && !instruments.empty() && mdQueryIntervalSeconds > 0
                    && std::chrono::steady_clock::now() >= nextMdQuery) {
                    // CTP MD push can silently stop while the trader session is
                    // still READY (SimNow front disconnect 4097). Re-query through
                    // the existing trader session; never create a second login.
                    session->queryDepthMarketData(instruments);
                    nextMdQuery = std::chrono::steady_clock::now()
                        + std::chrono::seconds(std::max(1, mdQueryIntervalSeconds));
                }
                if (i % 10 == 0) {
                    writeHealthFile(healthFile, session->state() == qf::SessionState::READY,
                        boundAccount, lastAccountQueryAt, lastPositionQueryAt);
                }
                if (i % 300 == 0) loadSchedule();
                if (bridge && !boundAccount.empty() && positionIntervalSeconds > 0
                    && i > 0 && i % (positionIntervalSeconds * 10L) == 0) {
                    publishQuery();
                }
                if (i % 10 == 0) {
                    std::error_code requestError;
                    auto request = std::filesystem::path(feeOutputDir) / "refresh.request";
                    if (std::filesystem::exists(request, requestError)) {
                        std::filesystem::remove(request, requestError);
                        feeRefreshNow = true;
                    }
                    std::time_t now = std::time(nullptr);
                    std::tm local = *std::localtime(&now);
                    char hhmm[6];
                    char day[9];
                    std::strftime(hhmm, sizeof(hhmm), "%H:%M", &local);
                    std::strftime(day, sizeof(day), "%Y%m%d", &local);
                    std::string feeKey = std::string(day) + ":" + hhmm;
                    if (feeRefreshNow
                        || (containsTime(feeRefreshTimes, hhmm) && feeKey != lastFeeTrigger)) {
                        lastFeeTrigger = feeKey;
                        feeRefreshNow = false;
                        std::cout << "[ctp] fee refresh " << hhmm << std::endl;
                        refreshFees();
                    }
                }
                if (queryEnabled && i % 10 == 0) {
                    std::time_t now = std::time(nullptr);
                    std::tm local = *std::localtime(&now);
                    char hhmm[6];
                    char day[9];
                    std::strftime(hhmm, sizeof(hhmm), "%H:%M", &local);
                    std::strftime(day, sizeof(day), "%Y%m%d", &local);
                    std::string key = std::string(day) + ":" + hhmm;
                    if ((hhmm == dayClose || hhmm == nightClose) && key != lastTrigger) {
                        lastTrigger = key;
                        std::cout << "[ctp] close query " << hhmm << std::endl;
                        publishQuery();
                    }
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

        shutdown();
        return 0;
    } catch (const std::exception& ex) {
        shutdown();
        std::cerr << "[ctp] error: " << ex.what() << "\n";
        return 1;
    }
}
