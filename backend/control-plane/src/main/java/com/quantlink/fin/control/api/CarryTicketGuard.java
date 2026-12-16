package com.quantlink.fin.control.api;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Pre-trade guard of the desk's order ticket.
 *
 * <p>It compares the trader's ticket with the limits the runner already
 * published (buy cap, sell floor, opportunity, version) and refuses anything
 * that is out of range, blocked, stale or based on a quote that has moved. It
 * never prices an option itself.</p>
 */
public final class CarryTicketGuard {
    private CarryTicketGuard() {
    }

    /** What the trader reviewed: side and limit price, plus the version and market price seen then. */
    public record Ticket(String instrumentId, String side, double price, int qty,
                         String timeInForce, String expectedVersion,
                         Double reviewedMarketPrice) {
    }

    public record Decision(boolean ok, String code, String message, Map<String, Object> detail) {
    }

    public static Decision check(Map<String, Object> expiryState, String stateVersion, boolean stale,
                                 Ticket ticket) {
        if (ticket == null || isBlank(ticket.instrumentId())) {
            return reject("TICKET_INVALID", "票据缺少合约");
        }
        if (ticket.qty() <= 0) {
            return reject("QTY_INVALID", "数量必须大于 0");
        }
        if (!(ticket.price() > 0)) {
            return reject("PRICE_INVALID", "委托限价必须大于 0");
        }
        String side = ticket.side() == null ? "" : ticket.side().toUpperCase();
        boolean buy = "B".equals(side) || "BUY".equals(side);
        boolean sell = "S".equals(side) || "SELL".equals(side);
        if (!buy && !sell) {
            return reject("SIDE_INVALID", "方向必须是 B 或 S");
        }
        if (expiryState == null) {
            return reject("STATE_MISSING", "运行体尚未上报该到期月，暂不能下单");
        }
        if (stale) {
            return reject("STATE_STALE", "运行体快照已过期，请等待恢复后重新复核");
        }
        String version = stateVersion == null ? "" : stateVersion;
        if (!isBlank(ticket.expectedVersion()) && !ticket.expectedVersion().equals(version)) {
            return reject("VERSION_CHANGED", "策略参数版本已变化（" + version + "），请重新复核");
        }
        if ("BLOCKED".equals(expiryState.get("openState"))) {
            return reject("OPEN_BLOCKED", "该到期月禁止开仓");
        }
        Map<String, Object> contract = null;
        for (Map<String, Object> row : CarrySnapshotView.rows(expiryState.get("contracts"))) {
            if (ticket.instrumentId().equals(row.get("instrumentId"))) {
                contract = row;
                break;
            }
        }
        if (contract == null) {
            return reject("CONTRACT_NOT_FOUND", "合约不在该到期月的期权链内");
        }
        String opportunity = contract.get("opportunity") == null
            ? "" : String.valueOf(contract.get("opportunity"));
        if (!(buy ? "BUY" : "SELL").equals(opportunity)) {
            return reject("NO_OPPORTUNITY", "该合约当前没有" + (buy ? "买入" : "卖出") + "候选机会");
        }
        Object limit = buy ? contract.get("buyCap") : contract.get("sellFloor");
        if (!(limit instanceof Number limitNumber)) {
            return reject("LIMIT_MISSING", "运行体未发布该合约的限价");
        }
        double price = ticket.price();
        if ((buy && price > limitNumber.doubleValue() + 1e-9)
            || (!buy && price < limitNumber.doubleValue() - 1e-9)) {
            return reject("PRICE_OUT_OF_RANGE", (buy ? "委托价高于策略限价上限 " : "委托价低于策略卖价下限 ")
                + limitNumber.doubleValue());
        }
        double tick = CarrySnapshotView.number(contract.get("tickSize"));
        if (tick > 0 && Math.abs(price / tick - Math.round(price / tick)) > 1e-6) {
            return reject("PRICE_NOT_ALIGNED", "委托价不是最小变动价位 " + tick + " 的整数倍");
        }
        Object market = buy ? contract.get("ask") : contract.get("bid");
        if (!(market instanceof Number marketNumber)) {
            return reject("NO_MARKET", "该方向没有市场报价");
        }
        if (ticket.reviewedMarketPrice() != null
            && Math.abs(ticket.reviewedMarketPrice() - marketNumber.doubleValue()) > 1e-9) {
            return reject("QUOTE_MOVED", "盘口已变化（" + marketNumber.doubleValue() + "），请重新复核");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("opportunity", opportunity);
        detail.put("limit", limitNumber.doubleValue());
        detail.put("marketPrice", marketNumber.doubleValue());
        detail.put("marketQty", buy ? contract.get("askQty") : contract.get("bidQty"));
        detail.put("theo", contract.get("theo"));
        detail.put("tickSize", tick);
        detail.put("version", version);
        return new Decision(true, "OK", "", detail);
    }

    private static Decision reject(String code, String message) {
        return new Decision(false, code, message, Map.of());
    }

    /** Failure decisions travel as HTTP 409 so the ticket re-enters the review step. */
    public static ResponseStatusException conflict(Decision decision) {
        return new ResponseStatusException(
            HttpStatus.CONFLICT, decision.code() + ": " + decision.message());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
