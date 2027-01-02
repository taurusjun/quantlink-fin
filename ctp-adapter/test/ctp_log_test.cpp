#include "ctp_log.h"

#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <string>
#include <unistd.h>

int main() {
    const std::string path = "/tmp/qf-ctp-log-test-" + std::to_string(getpid()) + ".jsonl";
    std::remove(path.c_str());
    setenv("QF_DEPLOY_ENV", "shadow", 1);
    qf::log::init("ctp-adapter", "test-instance", path);
    qf::log::info("ctp.order.submitted", {
        {"message", "order submitted"},
        {"client_order_id", 42},
        {"account_id", "SIM-TEST"},
        {"password", "plain-secret"},
        {"auth_code", "auth"},
        {"app_id", "app"},
        {"token", "tok"},
        {"price", 12.5},
        {"quantity", 3},
        {"line_text", "a\nb\"c\\d"},
    });
    qf::log::info("ctp.md.tick", {{"instrument_id", "au2612"}});
    qf::log::info("ctp.session.login.ready", {{"front_id", 1}});
    qf::log::info("ctp.query.account", {{"account_id", "SIM-TEST"}});
    qf::log::info("ctp.transport.aeron", {{"stream_id", 3140}});
    qf::log::info("ctp.rms", {{"limit", 1}});
    qf::log::error("ctp.system.error", {{"message", "failure"}, {"error", "boom"}});
    qf::log::flush();

    std::ifstream in(path);
    assert(in.good());
    std::string line;
    int lineCount = 0;
    bool sawOrder = false;
    bool sawMd = false;
    bool sawSession = false;
    bool sawQuery = false;
    bool sawTransport = false;
    bool sawRms = false;
    bool sawError = false;
    while (std::getline(in, line)) {
        ++lineCount;
        assert(line.find("\"schema_version\":\"1\"") != std::string::npos);
        assert(line.find("\"deploy_env\":\"shadow\"") != std::string::npos);
        assert(line.find("\"service\":\"ctp-adapter\"") != std::string::npos);
        assert(line.find("\"instance\":\"test-instance\"") != std::string::npos);
        assert(line.find("\"pid\":") != std::string::npos);
        assert(line.find("\"host\":\"") != std::string::npos);
        assert(line.find("\"thread\":\"") != std::string::npos);
        if (line.find("\"event\":\"ctp.order.submitted\"") != std::string::npos) {
            sawOrder = true;
            assert(line.find("\"type\":\"order\"") != std::string::npos);
            assert(line.find("\"client_order_id\":42") != std::string::npos);
            assert(line.find("\"price\":12.5") != std::string::npos);
            assert(line.find("\"quantity\":3") != std::string::npos);
            assert(line.find("\"password\":\"***\"") != std::string::npos);
            assert(line.find("\"auth_code\":\"***\"") != std::string::npos);
            assert(line.find("\"app_id\":\"***\"") != std::string::npos);
            assert(line.find("\"token\":\"***\"") != std::string::npos);
            assert(line.find("plain-secret") == std::string::npos);
            assert(line.find("a\\nb\\\"c\\\\d") != std::string::npos);
        }
        if (line.find("\"event\":\"ctp.md.tick\"") != std::string::npos) {
            sawMd = true;
            assert(line.find("\"type\":\"market_data\"") != std::string::npos);
        }
        if (line.find("\"event\":\"ctp.session.login.ready\"") != std::string::npos) {
            sawSession = true;
            assert(line.find("\"type\":\"session\"") != std::string::npos);
        }
        if (line.find("\"event\":\"ctp.query.account\"") != std::string::npos) {
            sawQuery = true;
            assert(line.find("\"type\":\"account\"") != std::string::npos);
        }
        if (line.find("\"event\":\"ctp.transport.aeron\"") != std::string::npos) {
            sawTransport = true;
            assert(line.find("\"type\":\"transport\"") != std::string::npos);
        }
        if (line.find("\"event\":\"ctp.rms\"") != std::string::npos) {
            sawRms = true;
            assert(line.find("\"type\":\"rms\"") != std::string::npos);
        }
        if (line.find("\"event\":\"ctp.system.error\"") != std::string::npos) {
            sawError = true;
            assert(line.find("\"level\":\"ERROR\"") != std::string::npos);
        }
        assert(line.back() == '}');
        assert(line.find('\n') == std::string::npos);
    }
    assert(lineCount == 7);
    assert(sawOrder && sawMd && sawSession && sawQuery && sawTransport && sawRms && sawError);
    std::filesystem::remove(path);
    unsetenv("QF_DEPLOY_ENV");

    const std::string envPath = "/tmp/qf-ctp-log-env-test-" + std::to_string(getpid()) + ".jsonl";
    std::remove(envPath.c_str());
    setenv("QF_LOG_FILE", envPath.c_str(), 1);
    qf::log::init("ctp-adapter", "env-instance");
    qf::log::info("ctp.system.env_file", {{"message", "env file"}});
    qf::log::flush();
    unsetenv("QF_LOG_FILE");
    {
        std::ifstream envIn(envPath);
        assert(envIn.good());
        std::string envLine;
        assert(std::getline(envIn, envLine));
        assert(envLine.find("\"instance\":\"env-instance\"") != std::string::npos);
        assert(envLine.find("\"event\":\"ctp.system.env_file\"") != std::string::npos);
    }
    std::filesystem::remove(envPath);
    std::cout << "ctp log tests OK\n";
    return 0;
}
