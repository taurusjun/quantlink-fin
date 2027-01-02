#pragma once

#include "ctp_session.h"

#include <algorithm>
#include <cstdint>
#include <map>
#include <sstream>
#include <string>

namespace qf {

struct OrderTifMapping {
    char timeCondition;
    char volumeCondition;
    int minVolume;
};

// CTP constants: GFD='3', IOC='4'; AV='1', CV='3'.
inline OrderTifMapping mapOrderTimeInForce(const std::string& timeInForce, int qty) {
    if (timeInForce == "FAK") {
        return {'4', '1', 1};
    }
    if (timeInForce == "IOC" || timeInForce == "FOK") {
        return {'4', '3', std::max(1, qty)};
    }
    return {'3', '1', 1};
}

inline int remainingQtyFromVolumeTotal(int volumeTotal) {
    return std::max(0, volumeTotal);
}

inline int originalQtyFromVolumeTotalOriginal(int volumeTotalOriginal) {
    return std::max(0, volumeTotalOriginal);
}

inline std::string orderStatusToReportStatus(char ctpStatus) {
    switch (ctpStatus) {
        case '0': return "FILLED";
        case '1':
        case '2': return "PARTIAL";
        case '3': return "OPEN";
        case '4':
        case '5': return "CANCELED";
        default: return "NEW";
    }
}

inline bool isTerminalOrderStatus(const std::string& status) {
    return status == "FILLED" || status == "CANCELED" || status == "REJECTED"
        || status == "EXPIRED" || status == "SEND_FAILED";
}

inline std::string normalizeTradeId(const std::string& account,
                                    const std::string& tradingDay,
                                    const std::string& rawTradeId) {
    const std::string accountPart = account.empty() ? "NA" : account;
    const std::string dayPart = tradingDay.empty() ? "NA" : tradingDay;
    const std::string rawPart = rawTradeId.empty() ? "NA" : rawTradeId;
    return accountPart + ":" + dayPart + ":" + rawPart;
}

/** Terminal-state stickiness and duplicate report suppression (called on event loop). */
class OrderStateTracker {
public:
    bool apply(const OrderReport& report, std::string* reason = nullptr) {
        auto& state = states_[report.clientOrderId];
        if (!state.seen) {
            state.seen = true;
            state.terminal = isTerminalOrderStatus(report.status);
            state.status = report.status;
            state.orderSysId = report.orderSysId;
            state.filledQty = report.filledQty;
            state.remainingQty = report.remainingQty;
            state.cancelFailed = report.status == "CANCEL_FAILED";
            return true;
        }
        if (state.terminal) {
            if (reason) {
                *reason = report.status == state.status
                    ? "duplicate_or_late_terminal" : "late_report_after_terminal";
            }
            return false;
        }
        if (report.status == "CANCEL_FAILED") {
            if (state.cancelFailed) {
                if (reason) *reason = "duplicate_cancel_failed";
                return false;
            }
            state.cancelFailed = true;
            return true;
        }
        if (report.status == state.status
            && report.orderSysId == state.orderSysId
            && report.filledQty == state.filledQty
            && report.remainingQty == state.remainingQty) {
            if (reason) *reason = "duplicate_report";
            return false;
        }
        state.cancelFailed = false;
        state.status = report.status;
        state.orderSysId = report.orderSysId;
        state.filledQty = report.filledQty;
        state.remainingQty = report.remainingQty;
        state.terminal = isTerminalOrderStatus(report.status);
        return true;
    }

    std::string status(std::uint64_t clientOrderId) const {
        auto it = states_.find(clientOrderId);
        return it == states_.end() ? "" : it->second.status;
    }

private:
    struct State {
        bool seen{false};
        bool terminal{false};
        bool cancelFailed{false};
        std::string status;
        std::string orderSysId;
        int filledQty{0};
        int remainingQty{0};
    };
    std::map<std::uint64_t, State> states_;
};

struct CtpOrderMeta {
    std::string instrumentId;
    std::string exchangeId;
    std::string requestId;
    std::string strategyKey;
    int frontId{0};
    int sessionId{0};
    std::uint64_t deploymentId{0};
    std::uint64_t deploymentGeneration{0};
    std::uint64_t orderEpoch{0};
    std::string routeId;
    std::string environment{"SHADOW"};
};

inline bool parseOrderMetaLine(const std::string& line, std::uint64_t& clientOrderId,
                               CtpOrderMeta& meta) {
    std::istringstream row(line);
    meta = CtpOrderMeta{};
    if (!(row >> clientOrderId >> meta.instrumentId >> meta.exchangeId
          >> meta.requestId >> meta.strategyKey)) {
        return false;
    }
    row >> meta.frontId >> meta.sessionId;
    row >> meta.deploymentId >> meta.deploymentGeneration >> meta.orderEpoch
        >> meta.routeId >> meta.environment;
    if (meta.environment.empty()) meta.environment = "SHADOW";
    return true;
}

inline std::string formatOrderMetaLine(std::uint64_t clientOrderId,
                                       const CtpOrderMeta& meta) {
    std::ostringstream out;
    out << clientOrderId << ' ' << meta.instrumentId << ' ' << meta.exchangeId << ' '
        << meta.requestId << ' ' << meta.strategyKey << ' '
        << meta.frontId << ' ' << meta.sessionId << ' '
        << meta.deploymentId << ' ' << meta.deploymentGeneration << ' '
        << meta.orderEpoch << ' ' << meta.routeId << ' ' << meta.environment << '\n';
    return out.str();
}

inline bool applyOrderMeta(const CtpOrderMeta* meta, OrderReport& report) {
    if (meta == nullptr) return false;
    report.requestId = meta->requestId;
    report.strategyKey = meta->strategyKey;
    report.deploymentId = meta->deploymentId;
    report.deploymentGeneration = meta->deploymentGeneration;
    report.orderEpoch = meta->orderEpoch;
    report.routeId = meta->routeId;
    report.environment = meta->environment;
    return true;
}

inline bool applyOrderMeta(const CtpOrderMeta* meta, TradeReport& report) {
    if (meta == nullptr) return false;
    report.requestId = meta->requestId;
    report.strategyKey = meta->strategyKey;
    report.deploymentId = meta->deploymentId;
    report.deploymentGeneration = meta->deploymentGeneration;
    report.orderEpoch = meta->orderEpoch;
    report.routeId = meta->routeId;
    report.environment = meta->environment;
    return true;
}

}  // namespace qf
