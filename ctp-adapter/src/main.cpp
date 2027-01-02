#include "ctp_config.h"
#include "ctp_log.h"
#include "ctp_runtime.h"
#include "ctp_session.h"
#include "sim_exchange.h"
#include "ctp_aeron_bridge.h"
#include "u50_replay.h"
#ifdef QF_WITH_CTP
#include "ctp_trader_session.h"
#endif

#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cstdlib>
#include <ctime>
#include <deque>
#include <filesystem>
#include <fstream>
#include <functional>
#include <iostream>
#include <memory>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

namespace {

std::string localStamp() {
    std::time_t now = std::time(nullptr);
    std::tm local{};
    localtime_r(&now, &local);
    char stamp[32];
    std::strftime(stamp, sizeof(stamp), "%Y-%m-%dT%H:%M:%S%z", &local);
    return std::string(stamp);
}

bool writeHealthFile(const std::string& path, bool loggedIn, const std::string& account,
                     const std::string& lastAccountQuery, const std::string& lastPositionQuery) {
    if (path.empty()) return true;
    std::ostringstream out;
    out << "loggedIn=" << (loggedIn ? "true" : "false") << "\n"
        << "account=" << account << "\n"
        << "updatedAt=" << localStamp() << "\n"
        << "lastAccountQuery=" << lastAccountQuery << "\n"
        << "lastPositionQuery=" << lastPositionQuery << "\n";
    std::string error;
    if (!qf::atomicWriteFile(path, out.str(), &error)) {
        qf::log::error("ctp.system.health_write_failed", {
            {"message", "health file write failed"}, {"path", path}, {"error", error}});
        return false;
    }
    return true;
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

bool writeFeeFilesAtomic(const std::string& feeOutputDir, const std::string& account,
                         const std::vector<qf::FeeRateSnapshot>& fees,
                         const std::vector<qf::MarginRateSnapshot>& margins) {
    bool ok = true;
    if (!fees.empty()) {
        std::ostringstream out;
        out << "instrument,exchange,fee_money_open,fee_money_close,"
               "fee_money_close_today,fee_volume_open,fee_volume_close,"
               "fee_volume_close_today,multiplier,prevSettle\n";
        for (const auto& fee : fees) {
            out << csvField(fee.instrumentId) << ','
                << csvField(fee.exchangeId) << ','
                << fee.openRatioByMoney << ','
                << fee.closeRatioByMoney << ','
                << fee.closeTodayRatioByMoney << ','
                << fee.openRatioByVolume << ','
                << fee.closeRatioByVolume << ','
                << fee.closeTodayRatioByVolume << ",1,0\n";
        }
        const std::string path =
            (std::filesystem::path(feeOutputDir) / (account + "-fees.csv")).string();
        std::string error;
        if (!qf::atomicWriteFile(path, out.str(), &error)) {
            qf::log::error("ctp.system.fee_refresh_write_failed", {
                {"message", "fee refresh file write failed"}, {"path", path}, {"error", error}});
            ok = false;
        }
    }
    if (!margins.empty()) {
        std::ostringstream out;
        out << "instrument,exchange,hedge_flag,"
               "long_margin_ratio_by_money,long_margin_ratio_by_volume,"
               "short_margin_ratio_by_money,short_margin_ratio_by_volume,"
               "is_relative\n";
        for (const auto& margin : margins) {
            out << csvField(margin.instrumentId) << ','
                << csvField(margin.exchangeId) << ','
                << hedgeFlagName(margin.hedgeFlag) << ','
                << margin.longMarginRatioByMoney << ','
                << margin.longMarginRatioByVolume << ','
                << margin.shortMarginRatioByMoney << ','
                << margin.shortMarginRatioByVolume << ','
                << (margin.isRelative ? "true" : "false") << '\n';
        }
        const std::string path =
            (std::filesystem::path(feeOutputDir) / (account + "-margins.csv")).string();
        std::string error;
        if (!qf::atomicWriteFile(path, out.str(), &error)) {
            qf::log::error("ctp.system.margin_refresh_write_failed", {
                {"message", "margin refresh file write failed"}, {"path", path}, {"error", error}});
            ok = false;
        }
    }
    return ok;
}

void usage() {
    std::cout << "usage: qf-ctp-adapter --config <ors_server.cfg> [--simulate] "
                 "[--instrument au2612] [--instrument ag2612] "
                 "[--venue-id SIMNOW] [--md-stream 1100] [--session-stream 4100] [--ors-id ...]\n";
}

}  // namespace

namespace {
std::string strip_trailing_slash(std::string value) {
    while (value.size() > 1 && value.back() == '/') value.pop_back();
    return value;
}
bool ends_with_env(const std::string& value, const std::string& env) {
    const auto path = std::filesystem::path(strip_trailing_slash(value)).lexically_normal();
    return path.is_absolute() && !path.empty() && path.filename() == env;
}
bool path_within(const std::string& value, const std::string& root) {
    const auto child = std::filesystem::path(strip_trailing_slash(value)).lexically_normal();
    const auto parent = std::filesystem::path(strip_trailing_slash(root)).lexically_normal();
    if (!child.is_absolute() || !parent.is_absolute()) return false;
    auto ci = child.begin();
    for (auto ri = parent.begin(); ri != parent.end(); ++ri, ++ci) {
        if (ci == child.end() || *ci != *ri) return false;
    }
    return ci != child.end();
}
}

int main(int argc, char** argv) {
    const char* envRaw = std::getenv("QF_DEPLOY_ENV");
    const std::string deployEnv = envRaw == nullptr ? std::string() : std::string(envRaw);
    if (deployEnv != "shadow" && deployEnv != "prod") {
        std::cerr << "QF_DEPLOY_ENV must be shadow or prod (got: "
                  << (deployEnv.empty() ? "<missing>" : deployEnv) << ")\n";
        return 2;
    }
    const char* dataRaw = std::getenv("QF_DATA_ROOT");
    const std::string dataRoot = dataRaw == nullptr ? std::string() : strip_trailing_slash(dataRaw);
    if (!ends_with_env(dataRoot, deployEnv)) {
        std::cerr << "QF_DATA_ROOT must be an absolute path ending in /" << deployEnv << "\n";
        return 2;
    }
    std::string logRoot = (std::filesystem::path("/var/log") / "quantlink-fin" / deployEnv).string();
    if (const char* logRootRaw = std::getenv("QF_LOG_ROOT"); logRootRaw != nullptr && *logRootRaw != '\0') {
        logRoot = strip_trailing_slash(logRootRaw);
        if (!ends_with_env(logRoot, deployEnv)) {
            std::cerr << "QF_LOG_ROOT must be an absolute path ending in /" << deployEnv << "\n";
            return 2;
        }
    }
    if (const char* logFile = std::getenv("QF_LOG_FILE"); logFile != nullptr && *logFile != '\0') {
        if (!path_within(logFile, logRoot)) {
            std::cerr << "QF_LOG_FILE must be under " << logRoot << "\n";
            return 2;
        }
    }
    if (const char* feeDir = std::getenv("QF_FEE_OUTPUT_DIR"); feeDir != nullptr && *feeDir != '\0') {
        if (!path_within(feeDir, dataRoot)) {
            std::cerr << "QF_FEE_OUTPUT_DIR must be under " << dataRoot << "\n";
            return 2;
        }
    }
    qf::log::init("ctp-adapter");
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
    std::string feeOutputDir = dataRoot + "/fee";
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
            qf::log::error("ctp.system.invalid_argument", {
                {"message", "unknown argument"}, {"argument", arg}});
            usage();
            return 2;
        }
    }

    if (configPath.empty()) {
        qf::log::error("ctp.system.config_required", {{"message", "--config is required"}});
        usage();
        return 2;
    }
    if (const char* feeDirEnv = std::getenv("QF_FEE_OUTPUT_DIR")) {
        if (*feeDirEnv != '\0') feeOutputDir = feeDirEnv;
    }
    long startupTimeoutMs = 10000;
    if (const char* value = std::getenv("QF_STARTUP_QUERY_TIMEOUT_MS")) {
        startupTimeoutMs = std::max(1L, std::atol(value));
    }
    long queryTimeoutMs = 5000;
    if (const char* value = std::getenv("QF_QUERY_TIMEOUT_MS")) {
        queryTimeoutMs = std::max(100L, std::atol(value));
    }

    qf::EventQueue eventQueue;
    qf::LatencyMetrics metrics;
    qf::DeadlineScheduler scheduler;
    qf::AsyncFileWriter fileWriter;
    qf::AsyncWorker feeWorker;
    std::unique_ptr<qf::CtpSession> session;
    std::unique_ptr<qf::CtpAeronBridge> bridge;
    bool shutdownDone = false;
    auto enqueueHigh = [&](std::function<void()> task) {
        if (!eventQueue.pushHigh(std::move(task))) {
            metrics.increment(qf::CounterId::HighRejected);
            qf::log::critical("ctp.transport.event_queue_full",
                {{"message", "high-priority event queue full; event dropped"}});
        }
    };
    auto shutdown = [&]() {
        if (shutdownDone) return;
        shutdownDone = true;
        if (session) {
            qf::CtpSession* sessionPtr = session.get();
            fileWriter.submit([sessionPtr] { sessionPtr->flushOrderMetaIfDirty(); });
        }
        feeWorker.close();
        if (session) session->logout();
        if (bridge) bridge->close();
        fileWriter.close();
        qf::log::info("ctp.system.metrics", {
            {"message", "adapter metrics"}, {"summary", metrics.summary()}});
        qf::log::info("ctp.system.event_queue", {
            {"message", "event queue metrics"},
            {"low_dropped", eventQueue.lowDropped()},
            {"high_rejected", eventQueue.highRejected()}});
    };
    auto enqueueHealth = [&](bool loggedIn, const std::string& lastAccount,
                             const std::string& lastPosition) {
        const std::string path = healthFile;
        const std::string account = boundAccount;
        fileWriter.submit([path, loggedIn, account, lastAccount, lastPosition] {
            writeHealthFile(path, loggedIn, account, lastAccount, lastPosition);
        });
    };

    try {
        qf::CtpConfig config = qf::CtpConfig::load(configPath);
        qf::log::info("ctp.session.config_loaded", {
            {"message", "config loaded"}, {"summary", config.summary()}});

        if (simulate) {
            qf::SimExchangeConfig simConfig;
            simConfig.seed = 42;
            simConfig.jitterTicks = 0.5;
            simConfig.latencyP50Ms = 2;
            simConfig.latencyP99Ms = 15;
            auto simulated = std::make_unique<qf::SimulatedExchangeSession>(simConfig);
            simulated->setReportHandler([](const qf::OrderReport& report) {
                qf::log::info("ctp.order.report", {
                    {"message", "order report"},
                    {"client_order_id", report.clientOrderId},
                    {"instrument_id", report.instrumentId},
                    {"status", report.status},
                    {"filled_quantity", report.filledQty},
                    {"remaining_quantity", report.remainingQty},
                    {"avg_price", report.avgPrice},
                });
            });
            session = std::move(simulated);
            qf::log::info("ctp.session.mode", {
                {"message", "simulation mode"}, {"mode", "simulation"}});
        } else {
#ifdef QF_WITH_CTP
            session = std::make_unique<qf::CtpLiveSession>(config);
            qf::log::info("ctp.session.mode", {
                {"message", "live CTP mode"}, {"mode", "live"}});
#else
            qf::log::error("ctp.session.live_not_built", {
                {"message", "live CTP is not built in this binary; build on Linux with CTP SDK or pass --simulate"}});
            shutdown();
            return 3;
#endif
        }

        if (healthFile.empty()) {
            healthFile = dataRoot + "/health/ors-" + boundAccount + ".health";
        }
        enqueueHealth(false, "", "");
        if (!session->login()) {
            qf::log::error("ctp.session.login_failed", {{"message", "session login failed"}});
            enqueueHealth(false, "", "");
            shutdown();
            return 4;
        }
        enqueueHealth(true, "", "");
        qf::log::info("ctp.session.login_ready", {
            {"message", "session login ok"}, {"state", static_cast<int>(session->state())}});

        if (instruments.empty()) {
            instruments = {"au2612", "ag2612"};
        }
        if (!skipMd) {
            if (!session->subscribe(instruments)) {
                // Keep the trader/bridge process alive. The MD front can be
                // rate-limited or still draining a previous session; the main
                // loop retries its own MD session on a deadline.
                qf::log::warn("ctp.md.subscribe_retry",
                    {{"message", "market data subscribe failed; will retry"}});
            }
            qf::log::info("ctp.md.subscribed", {
                {"message", "market data subscribed"}, {"instrument_count", instruments.size()}});
        } else {
            qf::log::info("ctp.md.disabled", {{"message", "market data disabled"}});
        }
        if (localCtpFeed) {
#ifdef QF_WITH_CTP
            auto* live = dynamic_cast<qf::CtpLiveSession*>(session.get());
            if (live != nullptr) {
                live->feedSnapshot(instruments.front(), orderPrice - 0.02, orderPrice,
                    orderPrice - 0.01, 100, 100);
                qf::log::info("ctp.md.local_snapshot_fed", {
                    {"message", "LocalCTP snapshot fed"},
                    {"instrument_id", instruments.front()}});
            }
#endif
        }
        std::vector<qf::Tick> replayTicks;
        if (!skipMd && simulate && !replayPath.empty()) {
            qf::U50CsvReplay::Stats stats;
            replayTicks = qf::U50CsvReplay::load(replayPath, instruments, 1000, &stats);
            qf::log::info("ctp.md.replay_loaded", {
                {"message", "replay loaded"},
                {"rows", stats.rows},
                {"emitted", stats.emitted},
                {"malformed", stats.malformed}});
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
            qf::log::info("ctp.order.placed", {
                {"message", "order placed"},
                {"client_order_id", report.clientOrderId},
                {"request_id", report.requestId},
                {"instrument_id", report.instrumentId},
                {"status", report.status},
                {"filled_quantity", report.filledQty},
                {"remaining_quantity", report.remainingQty},
                {"avg_price", report.avgPrice}});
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
                qf::log::info("ctp.order.cancel_result", {
                    {"message", "cancel result"},
                    {"client_order_id", cancelOrderId},
                    {"status", cancelReport.status},
                    {"remaining_quantity", cancelReport.remainingQty}});
                std::this_thread::sleep_for(std::chrono::seconds(2));
            }
        } else {
            qf::log::info("ctp.order.read_only",
                {{"message", "read-only: no order sent (add --order to send)"}});
        }

        if (!aeronDir.empty()) {
            bridge = std::make_unique<qf::CtpAeronBridge>(aeronDir, *session,
                eventQueue, metrics, fileWriter,
                mdStream, orderStream, updateStream, tradeStream, cancelStream,
                agentId, boundAccount, expectedFencingToken, positionStream, accountStream,
                orderSnapshotStream, tradeSnapshotStream,
                venueId, environment,
                mdChannel, orderChannel, cancelChannel, updateChannel, tradeChannel,
                positionChannel, accountChannel, orderSnapshotChannel, tradeSnapshotChannel,
                sessionStream, "aeron:ipc", orsId);
            if (!skipMd && !instruments.empty()) {
                session->queryDepthMarketData(instruments);
            }
        }

        std::string lastAccountQueryAt;
        std::string lastPositionQueryAt;
        bool queryEnabled = true;
        std::string dayClose = "15:00";
        std::string nightClose = "02:30";
        std::string lastTrigger;
        std::string lastFeeTrigger;
        const char* scheduleEnv = std::getenv("QF_QUERY_SCHEDULE_FILE");
        const std::string scheduleFile = scheduleEnv == nullptr
            ? dataRoot + "/ctp-query-schedule.conf" : scheduleEnv;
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
        loadSchedule();

        qf::AsyncQueryScheduler queryScheduler(std::chrono::milliseconds(1100),
                                               std::chrono::milliseconds(queryTimeoutMs));
        std::uint64_t nextQueryToken = 1;
        std::deque<qf::QueryKind> startupQueue;
        std::deque<qf::QueryKind> runtimeQueryQueue;
        std::array<bool, 4> startupRequired{false, false, false, false};
        std::array<bool, 4> startupDone{false, false, false, false};
        std::array<bool, 4> startupOk{false, false, false, false};
        bool startupActive = false;
        bool startupFailed = false;
        qf::TimePoint startupDeadline = qf::TimePoint::max();
        std::atomic<bool> feeRefreshInFlight{false};
        qf::AccountSnapshot latestAccount;
        bool haveAccount = false;
        std::vector<qf::PositionSnapshot> latestPositions;
        bool havePositions = false;

        auto noteStartupResult = [&](qf::QueryKind kind, bool ok) {
            const auto index = static_cast<std::size_t>(kind);
            if (!startupActive || !startupRequired[index] || startupDone[index]) return;
            startupDone[index] = true;
            startupOk[index] = ok;
            if (!ok) startupFailed = true;
        };

        auto retryOrFailStartup = [&](qf::QueryKind kind, const std::string& error) {
            const auto index = static_cast<std::size_t>(kind);
            const bool transient = error.find("rc=-2") != std::string::npos
                || error.find("rc=-3") != std::string::npos
                || error.find("session not ready") != std::string::npos;
            if (startupActive && startupRequired[index] && !startupDone[index] && transient) {
                startupQueue.push_back(kind);
                return;
            }
            noteStartupResult(kind, false);
        };

        auto startQuery = [&](qf::QueryKind kind) -> bool {
            const auto now = qf::SteadyClock::now();
            if (!queryScheduler.canStart(kind, now)) return false;
            if (feeRefreshInFlight.load(std::memory_order_relaxed)) return false;
            const std::uint64_t token = nextQueryToken++;
            const auto startedAt = now;
            std::uint64_t sessionRequestId = 0;
            switch (kind) {
                case qf::QueryKind::Account:
                    sessionRequestId = session->queryAccountAsync(
                        [&, token, startedAt](bool ok, const qf::AccountSnapshot& data,
                                              const std::string& error) {
                            enqueueHigh([&, token, startedAt, ok, data, error] {
                                if (!queryScheduler.finish(qf::QueryKind::Account, token)) return;
                                metrics.observeSince(qf::MetricId::QueryRoundTrip, startedAt);
                                if (!ok) {
                                    metrics.increment(qf::CounterId::QueryErrors);
                                    qf::log::warn("ctp.query.failed", {
                                        {"message", "account query failed"},
                                        {"kind", "account"}, {"error", error}});
                                    retryOrFailStartup(qf::QueryKind::Account, error);
                                    return;
                                }
                                latestAccount = data;
                                haveAccount = true;
                                lastAccountQueryAt = localStamp();
                                noteStartupResult(qf::QueryKind::Account, true);
                                if (bridge) bridge->publishAccount(boundAccount, data);
                            });
                        });
                    break;
                case qf::QueryKind::Positions:
                    sessionRequestId = session->queryPositionsAsync(
                        [&, token, startedAt](bool ok,
                                              const std::vector<qf::PositionSnapshot>& data,
                                              const std::string& error) {
                            enqueueHigh([&, token, startedAt, ok, data, error] {
                                if (!queryScheduler.finish(qf::QueryKind::Positions, token)) return;
                                metrics.observeSince(qf::MetricId::QueryRoundTrip, startedAt);
                                if (!ok) {
                                    metrics.increment(qf::CounterId::QueryErrors);
                                    qf::log::warn("ctp.query.failed", {
                                        {"message", "positions query failed"},
                                        {"kind", "positions"}, {"error", error}});
                                    retryOrFailStartup(qf::QueryKind::Positions, error);
                                    return;
                                }
                                latestPositions = data;
                                havePositions = true;
                                lastPositionQueryAt = localStamp();
                                noteStartupResult(qf::QueryKind::Positions, true);
                                if (bridge) bridge->publishPositions(boundAccount, data);
                            });
                        });
                    break;
                case qf::QueryKind::Orders:
                    sessionRequestId = session->queryOrdersAsync(
                        [&, token, startedAt](bool ok,
                                              const std::vector<qf::OrderSnapshot>& data,
                                              const std::string& error) {
                            enqueueHigh([&, token, startedAt, ok, data, error] {
                                if (!queryScheduler.finish(qf::QueryKind::Orders, token)) return;
                                metrics.observeSince(qf::MetricId::QueryRoundTrip, startedAt);
                                if (!ok) {
                                    metrics.increment(qf::CounterId::QueryErrors);
                                    qf::log::warn("ctp.query.failed", {
                                        {"message", "orders query failed"},
                                        {"kind", "orders"}, {"error", error}});
                                    retryOrFailStartup(qf::QueryKind::Orders, error);
                                    return;
                                }
                                noteStartupResult(qf::QueryKind::Orders, true);
                                if (bridge) {
                                    bridge->publishOrderSnapshot(
                                        boundAccount, data, qf::epochNanos());
                                }
                            });
                        });
                    break;
                case qf::QueryKind::Trades:
                    sessionRequestId = session->queryTradesAsync(
                        [&, token, startedAt](bool ok,
                                              const std::vector<qf::TradeSnapshot>& data,
                                              const std::string& error) {
                            enqueueHigh([&, token, startedAt, ok, data, error] {
                                if (!queryScheduler.finish(qf::QueryKind::Trades, token)) return;
                                metrics.observeSince(qf::MetricId::QueryRoundTrip, startedAt);
                                if (!ok) {
                                    metrics.increment(qf::CounterId::QueryErrors);
                                    qf::log::warn("ctp.query.failed", {
                                        {"message", "trades query failed"},
                                        {"kind", "trades"}, {"error", error}});
                                    retryOrFailStartup(qf::QueryKind::Trades, error);
                                    return;
                                }
                                noteStartupResult(qf::QueryKind::Trades, true);
                                if (bridge) {
                                    bridge->publishTradeSnapshot(
                                        boundAccount, data, qf::epochNanos());
                                }
                            });
                        });
                    break;
                default:
                    return false;
            }
            if (!queryScheduler.tryStart(kind, token, sessionRequestId, startedAt)) {
                qf::log::warn("ctp.query.register_failed", {
                    {"message", "failed to register async query"},
                    {"kind", qf::queryKindName(kind)}});
                if (sessionRequestId > 0) session->cancelQuery(sessionRequestId);
                return false;
            }
            return true;
        };

        auto enqueueRuntimeQueryBatch = [&]() {
            if (!bridge || boundAccount.empty() || startupActive) return;
            const qf::QueryKind kinds[] = {
                qf::QueryKind::Account, qf::QueryKind::Positions,
                qf::QueryKind::Orders, qf::QueryKind::Trades};
            for (auto kind : kinds) {
                if (queryScheduler.isActive(kind)) continue;
                if (std::find(runtimeQueryQueue.begin(), runtimeQueryQueue.end(), kind)
                    == runtimeQueryQueue.end()) {
                    runtimeQueryQueue.push_back(kind);
                }
            }
        };
        auto launchStartupQueries = [&]() {
            while (!startupQueue.empty()) {
                const auto kind = startupQueue.front();
                if (!startQuery(kind)) break;
                startupQueue.pop_front();
            }
        };
        auto launchRuntimeQueries = [&]() {
            while (!runtimeQueryQueue.empty()) {
                const auto kind = runtimeQueryQueue.front();
                if (queryScheduler.isActive(kind)) {
                    runtimeQueryQueue.pop_front();
                    continue;
                }
                if (!startQuery(kind)) break;
                runtimeQueryQueue.pop_front();
            }
        };
        auto triggerFeeRefresh = [&]() -> bool {
            if (boundAccount.empty() || instruments.empty() || startupActive) return false;
            for (std::size_t i = 0; i < static_cast<std::size_t>(qf::QueryKind::Count); ++i) {
                if (queryScheduler.isActive(static_cast<qf::QueryKind>(i))) return false;
            }
            if (feeRefreshInFlight.exchange(true)) return false;
            const auto instrumentsCopy = instruments;
            const auto account = boundAccount;
            const auto outputDir = feeOutputDir;
            const bool submitted = feeWorker.submit([&, instrumentsCopy, account, outputDir] {
                try {
                    const auto fees = session->queryFeeRates(instrumentsCopy);
                    const auto margins = session->queryMarginRates(instrumentsCopy);
                    if (fees.empty() && margins.empty()) {
                        qf::log::warn("ctp.system.fee_refresh_no_rows",
                            {{"message", "fee refresh returned no rows"}});
                    } else {
                        fileWriter.submit([outputDir, account, fees, margins] {
                            writeFeeFilesAtomic(outputDir, account, fees, margins);
                        });
                    }
                    qf::log::info("ctp.system.fee_refresh", {
                        {"message", "fee refresh completed"},
                        {"account_id", account},
                        {"fees", fees.size()},
                        {"margins", margins.size()}});
                } catch (const std::exception& ex) {
                    qf::log::error("ctp.system.fee_refresh_failed", {
                        {"message", "fee refresh failed"}, {"error", ex.what()}});
                }
                feeRefreshInFlight.store(false, std::memory_order_relaxed);
            });
            if (!submitted) {
                feeRefreshInFlight.store(false, std::memory_order_relaxed);
                return false;
            }
            return true;
        };

        if (bridge && !boundAccount.empty()) {
            for (int i = 0; i < 4; ++i) startupRequired[static_cast<std::size_t>(i)] = true;
            startupActive = true;
            startupQueue = {qf::QueryKind::Account, qf::QueryKind::Positions,
                            qf::QueryKind::Orders, qf::QueryKind::Trades};
            startupDeadline = qf::SteadyClock::now()
                + std::chrono::milliseconds(startupTimeoutMs);
        }

        scheduler.scheduleEvery("health", std::chrono::seconds(1), [&] {
            const std::string path = healthFile;
            const std::string account = boundAccount;
            const bool loggedIn = session && session->state() == qf::SessionState::READY;
            fileWriter.submit([path, loggedIn, account, lastAccountQueryAt, lastPositionQueryAt] {
                writeHealthFile(path, loggedIn, account, lastAccountQueryAt,
                                lastPositionQueryAt);
            });
        });
        scheduler.scheduleEvery("load_schedule", std::chrono::seconds(30), [&] {
            loadSchedule();
        });
        scheduler.scheduleEvery("order_meta_flush", std::chrono::seconds(1), [&] {
            qf::CtpSession* sessionPtr = session.get();
            if (sessionPtr == nullptr) return;
            fileWriter.submit([sessionPtr] { sessionPtr->flushOrderMetaIfDirty(); });
        });
        if (!skipMd) {
            scheduler.scheduleEvery("md_watchdog", std::chrono::seconds(5), [&] {
                if (session && !session->ensureMarketData()) {
                    qf::log::warn("ctp.md.reconnect_failed",
                        {{"message", "market data reconnect failed"}});
                }
            });
        }
        if (!skipMd && mdQueryIntervalSeconds > 0) {
            scheduler.scheduleEvery("md_query", std::chrono::seconds(
                std::max(1, mdQueryIntervalSeconds)), [&] {
                if (session && !instruments.empty()) session->queryDepthMarketData(instruments);
            });
        }
        if (positionIntervalSeconds > 0) {
            scheduler.scheduleEvery("position_query", std::chrono::seconds(
                std::max(1, positionIntervalSeconds)), [&] {
                enqueueRuntimeQueryBatch();
            });
        }
        scheduler.scheduleEvery("runtime_checks", std::chrono::seconds(1), [&] {
            if (startupActive) return;
            if (session && session->state() == qf::SessionState::READY) {
                fileWriter.submit([&] {
                    std::error_code ec;
                    const auto request =
                        std::filesystem::path(feeOutputDir) / "refresh.request";
                    if (std::filesystem::exists(request, ec)) {
                        std::filesystem::remove(request, ec);
                        enqueueHigh([&] { feeRefreshNow = true; });
                    }
                });
            }
            std::time_t now = std::time(nullptr);
            std::tm local{};
            localtime_r(&now, &local);
            char hhmm[6];
            char day[9];
            std::strftime(hhmm, sizeof(hhmm), "%H:%M", &local);
            std::strftime(day, sizeof(day), "%Y%m%d", &local);
            const std::string feeKey = std::string(day) + ":" + hhmm;
            if (feeRefreshNow
                || (containsTime(feeRefreshTimes, hhmm) && feeKey != lastFeeTrigger)) {
                if (triggerFeeRefresh()) {
                    lastFeeTrigger = feeKey;
                    feeRefreshNow = false;
                    qf::log::info("ctp.system.fee_refresh_scheduled", {
                        {"message", "fee refresh scheduled"}, {"time", hhmm}});
                }
            }
            if (queryEnabled) {
                const std::string key = std::string(day) + ":" + hhmm;
                if ((hhmm == dayClose || hhmm == nightClose) && key != lastTrigger) {
                    lastTrigger = key;
                    qf::log::info("ctp.system.close_query", {
                        {"message", "close query scheduled"}, {"time", hhmm}});
                    enqueueRuntimeQueryBatch();
                }
            }
        });

        const bool runLoop = startupActive || streamSeconds > 0 || daemonMode;
        if (runLoop) {
            qf::log::info("ctp.session.streaming", {
                {"message", "streaming"}, {"daemon", daemonMode}});
            const auto streamDeadline = (streamSeconds > 0 && !daemonMode)
                ? qf::SteadyClock::now() + std::chrono::seconds(streamSeconds)
                : qf::TimePoint::max();
            while (true) {
                const auto loopNow = qf::SteadyClock::now();
                if (bridge && bridge->fatal()) {
                    qf::log::error("ctp.transport.aeron_unavailable", {
                        {"message", "Aeron media driver unavailable; stopping adapter"}});
                    break;
                }
                if (startupActive && loopNow >= startupDeadline) {
                    qf::log::critical("ctp.session.startup_query_timeout", {
                        {"message", "startup query timeout; refusing to become ready"},
                        {"timeout_ms", startupTimeoutMs}});
                    startupFailed = true;
                    break;
                }
                if (startupFailed) {
                    qf::log::error("ctp.session.startup_query_failed", {
                        {"message", "startup query failed; fail-closed"}});
                    break;
                }
                if (!startupActive && !daemonMode && streamSeconds > 0
                    && loopNow >= streamDeadline) {
                    break;
                }
                if (!startupActive && !daemonMode && streamSeconds <= 0) break;

                if (bridge) {
                    const auto pollStart = qf::SteadyClock::now();
                    qf::drainWithBudget([&] { return bridge->poll(); },
                                        std::chrono::microseconds(2000));
                    metrics.observeSince(qf::MetricId::AerPoll, pollStart);
                }
                if (session) session->poll();

                launchStartupQueries();
                launchRuntimeQueries();

                qf::EventQueue::Event event;
                const auto highDeadline = qf::SteadyClock::now()
                    + std::chrono::milliseconds(2);
                int highCount = 0;
                while (highCount < 512 && eventQueue.popHigh(event)) {
                    const auto eventStart = qf::SteadyClock::now();
                    try {
                        if (event) event();
                    } catch (const std::exception& ex) {
                        qf::log::error("ctp.system.event_failed", {
                            {"message", "event handling failed"}, {"error", ex.what()}});
                    } catch (...) {
                        qf::log::error("ctp.system.event_failed", {
                            {"message", "event handling failed"}, {"error", "unknown"}});
                    }
                    metrics.observeSince(qf::MetricId::EventProcess, eventStart);
                    event = nullptr;
                    ++highCount;
                    if ((highCount & 31) == 0
                        && qf::SteadyClock::now() >= highDeadline) {
                        break;
                    }
                }

                scheduler.runDue(qf::SteadyClock::now());
                launchStartupQueries();
                launchRuntimeQueries();

                if (eventQueue.highSize() == 0) {
                    const auto lowDeadline = qf::SteadyClock::now()
                        + std::chrono::milliseconds(2);
                    int lowCount = 0;
                    while (lowCount < 64 && eventQueue.popLow(event)) {
                        const auto eventStart = qf::SteadyClock::now();
                        try {
                            if (event) event();
                        } catch (const std::exception& ex) {
                            qf::log::error("ctp.system.event_failed", {
                                {"message", "event handling failed"}, {"error", ex.what()}});
                        } catch (...) {
                            qf::log::error("ctp.system.event_failed", {
                                {"message", "event handling failed"}, {"error", "unknown"}});
                        }
                        metrics.observeSince(qf::MetricId::EventProcess, eventStart);
                        event = nullptr;
                        ++lowCount;
                        if ((lowCount & 15) == 0
                            && qf::SteadyClock::now() >= lowDeadline) {
                            break;
                        }
                    }
                }

                const auto expireNow = qf::SteadyClock::now();
                for (const auto& expired : queryScheduler.expire(expireNow)) {
                    if (expired.sessionRequestId > 0) {
                        session->cancelQuery(expired.sessionRequestId);
                    }
                    metrics.increment(qf::CounterId::QueryTimeouts);
                    qf::log::warn("ctp.query.timeout", {
                        {"message", "query timeout; response discarded"},
                        {"kind", qf::queryKindName(expired.kind)},
                        {"request_id", expired.sessionRequestId}});
                    const auto index = static_cast<std::size_t>(expired.kind);
                    if (startupActive && startupRequired[index] && !startupDone[index]) {
                        startupFailed = true;
                    }
                }

                if (startupActive && !startupFailed) {
                    bool allDone = true;
                    bool allOk = true;
                    for (std::size_t i = 0; i < startupRequired.size(); ++i) {
                        if (!startupRequired[i]) continue;
                        allDone = allDone && startupDone[i];
                        allOk = allOk && startupOk[i];
                    }
                    if (allDone) {
                        startupActive = false;
                        if (!allOk) startupFailed = true;
                        else qf::log::info("ctp.session.startup_ready",
                            {{"message", "startup queries ready"}});
                    }
                }
                if (startupFailed) break;

                const auto after = qf::SteadyClock::now();
                if (!startupActive && !daemonMode && streamSeconds > 0
                    && after >= streamDeadline) {
                    break;
                }
                if (!startupActive && !daemonMode && streamSeconds <= 0) break;

                qf::TimePoint wakeAt = scheduler.nextDeadline();
                const auto queryDeadline = queryScheduler.nextDeadline();
                if (queryDeadline < wakeAt) wakeAt = queryDeadline;
                if (!startupQueue.empty() || !runtimeQueryQueue.empty()) {
                    if (!feeRefreshInFlight.load(std::memory_order_relaxed)) {
                        const auto lastStart = queryScheduler.lastStart();
                        if (lastStart == qf::TimePoint::max()) {
                            wakeAt = std::min(wakeAt, after);
                        } else {
                            const auto launchAt = lastStart + queryScheduler.minInterval();
                            if (launchAt < wakeAt) wakeAt = launchAt;
                        }
                    }
                }
                if (startupActive && startupDeadline < wakeAt) wakeAt = startupDeadline;
                if (bridge || simulate) {
                    const auto idleCap = after + std::chrono::milliseconds(1);
                    if (idleCap < wakeAt) wakeAt = idleCap;
                }
                if (wakeAt < after) wakeAt = after;
                if (wakeAt > after) {
                    const auto waitStart = qf::SteadyClock::now();
                    eventQueue.waitUntil(wakeAt);
                    metrics.observeSince(qf::MetricId::EventLoopWait, waitStart);
                } else {
                    eventQueue.waitUntil(after);
                }
            }
            if (startupFailed) {
                shutdown();
                return 6;
            }
        }

        if (simulate) {
            // Default async methods in CtpSession are synchronous for the
            // simulation sessions; this keeps CLI summary output available.
            session->queryAccountAsync([&](bool ok, const qf::AccountSnapshot& account,
                                           const std::string&) {
                if (ok) {
                    latestAccount = account;
                    haveAccount = true;
                }
            });
            session->queryPositionsAsync([&](bool ok,
                                            const std::vector<qf::PositionSnapshot>& positions,
                                            const std::string&) {
                if (ok) {
                    latestPositions = positions;
                    havePositions = true;
                }
            });
        }
        if (haveAccount) {
            qf::log::info("ctp.account.snapshot", {
                {"message", "account snapshot"},
                {"balance", latestAccount.balance},
                {"available", latestAccount.available}});
        }
        if (havePositions) {
            for (const auto& position : latestPositions) {
                qf::log::info("ctp.account.position", {
                    {"message", "position snapshot"},
                    {"instrument_id", position.instrumentId},
                    {"long_quantity", position.longQty},
                    {"short_quantity", position.shortQty}});
            }
        }

        shutdown();
        return 0;
    } catch (const std::exception& ex) {
        shutdown();
        qf::log::error("ctp.system.fatal", {
            {"message", "adapter failed"}, {"error", ex.what()}});
        return 1;
    }
}
