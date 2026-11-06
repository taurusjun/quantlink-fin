#pragma once

#include <algorithm>
#include <cctype>
#include <fstream>
#include <sstream>
#include <stdexcept>
#include <string>
#include <unordered_map>

namespace qf {

/**
 * CTP connection configuration. The key names intentionally match the
 * quantlink-trading `ors_server.cfg` so an existing config can be reused.
 */
struct CtpConfig {
    std::string frontAddrTrader;
    std::string frontAddrMd;
    std::string brokerId;
    std::string investorId;
    std::string investorIdShfe;
    std::string investorIdDce;
    std::string investorIdZce;
    std::string investorIdCffex;
    std::string password;
    std::string authCode;
    std::string appId;
    bool productionMode{true};

    static CtpConfig load(const std::string& path) {
        std::ifstream in(path);
        if (!in) {
            throw std::runtime_error("cannot open config: " + path);
        }
        std::unordered_map<std::string, std::string> values;
        std::string line;
        while (std::getline(in, line)) {
            auto hash = line.find('#');
            if (hash != std::string::npos) {
                line = line.substr(0, hash);
            }
            auto eq = line.find('=');
            if (eq == std::string::npos) {
                continue;
            }
            std::string key = trim(line.substr(0, eq));
            std::string value = trim(line.substr(eq + 1));
            if (!key.empty()) {
                values[key] = value;
            }
        }

        CtpConfig c;
        c.frontAddrTrader = get(values, "FRONT_ADDR_ORS");
        c.frontAddrMd = get(values, "FRONT_ADDR_MD");
        c.brokerId = get(values, "BROKER_ID");
        c.investorId = get(values, "INVESTOR_ID");
        c.investorIdShfe = getOr(values, "INVESTOR_ID_SHFE", c.investorId);
        c.investorIdDce = getOr(values, "INVESTOR_ID_DCE", c.investorId);
        c.investorIdZce = getOr(values, "INVESTOR_ID_ZCE", c.investorId);
        c.investorIdCffex = getOr(values, "INVESTOR_ID_CFFEX", c.investorId);
        c.password = get(values, "PASSWORD");
        c.authCode = get(values, "AUTH_CODE");
        c.appId = get(values, "APP_ID");
        std::string production = getOr(values, "PRODUCTION_MODE", "1");
        c.productionMode = production != "0" && production != "false" && production != "FALSE";
        c.validate();
        return c;
    }

    void validate() const {
        if (frontAddrTrader.empty()) {
            throw std::runtime_error("FRONT_ADDR_ORS is required");
        }
        if (frontAddrMd.empty()) {
            throw std::runtime_error("FRONT_ADDR_MD is required");
        }
        if (brokerId.empty()) {
            throw std::runtime_error("BROKER_ID is required");
        }
        if (investorId.empty()) {
            throw std::runtime_error("INVESTOR_ID is required");
        }
    }

    /**
     * Redacted, safe to log.
     */
    std::string summary() const {
        std::ostringstream out;
        out << "trader=" << frontAddrTrader
            << " md=" << frontAddrMd
            << " broker=" << brokerId
            << " investor=" << investorId
            << " production=" << (productionMode ? "1" : "0")
            << " authCode=" << redact(authCode)
            << " appId=" << redact(appId);
        return out.str();
    }

private:
    static std::string trim(const std::string& value) {
        auto begin = value.begin();
        while (begin != value.end() && std::isspace(static_cast<unsigned char>(*begin))) {
            ++begin;
        }
        auto end = value.end();
        while (end != begin && std::isspace(static_cast<unsigned char>(*(end - 1)))) {
            --end;
        }
        return std::string(begin, end);
    }

    static std::string get(const std::unordered_map<std::string, std::string>& values,
                           const std::string& key) {
        auto it = values.find(key);
        return it == values.end() ? std::string() : it->second;
    }

    static std::string getOr(const std::unordered_map<std::string, std::string>& values,
                             const std::string& key, const std::string& fallback) {
        auto value = get(values, key);
        return value.empty() ? fallback : value;
    }

    static std::string redact(const std::string& value) {
        return value.empty() ? "<empty>" : "***";
    }
};

}  // namespace qf
