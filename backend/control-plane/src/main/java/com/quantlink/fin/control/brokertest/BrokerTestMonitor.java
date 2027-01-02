package com.quantlink.fin.control.brokertest;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.mapper.BrokerTestMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.control.market.WsJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The order-frequency monitoring a broker asks to see in its acceptance test.
 * It exists for that test's report and is no part of daily monitoring: it is
 * off unless {@code QF_BROKER_TEST_ACCOUNT} names the account under test,
 * counts only that account, and keeps its warnings in its own table instead of
 * the system alerts. It warns; it never blocks an order.
 *
 * <p>Whether a rule is firing is read from the stored open warning, so a
 * restart or a failed write is picked up by the next pass.</p>
 */
@Service
public class BrokerTestMonitor {
    private static final Logger log = LoggerFactory.getLogger(BrokerTestMonitor.class);
    private static final int MAX_WINDOW_SECONDS = 604_800;

    public record Rule(String metric, int threshold, int windowSeconds, boolean enabled, int count,
                       boolean breached, Object updatedAt) {
    }

    public record Status(boolean enabled, String accountId, List<Rule> rules) {
    }

    private final BrokerTestMapper mapper;
    private final MarketDataBroadcaster broadcaster;
    private final String accountId;
    private List<Rule> published = List.of();

    public BrokerTestMonitor(BrokerTestMapper mapper, MarketDataBroadcaster broadcaster,
                             @Value("${qf.broker-test.account:}") String accountId) {
        this.mapper = mapper;
        this.broadcaster = broadcaster;
        this.accountId = accountId.trim();
        if (enabled()) log.warn("[broker-test] order-frequency monitoring is ON for account={}", this.accountId, QuantLinkLog.event("fin.control.system.broker_test_monitor"));
    }

    private boolean enabled() {
        return !accountId.isEmpty();
    }

    @Scheduled(fixedDelay = 2_000)
    public synchronized void evaluate() {
        if (!enabled()) return;
        try {
            List<String> fired = new ArrayList<>();
            List<Rule> rules = new ArrayList<>();
            for (Map<String, Object> row : mapper.rules(accountId)) {
                Rule rule = rule(row);
                rules.add(rule);
                if (settle(rule, row)) fired.add(rule.metric());
            }
            publish(rules, fired);
        } catch (RuntimeException ex) {
            log.error("[broker-test] evaluation failed; retried on the next pass", QuantLinkLog.event("fin.control.system.broker_test_monitor"), ex);
        }
    }

    /** Brings the stored warning in line with the count; true when this pass opened one. */
    private boolean settle(Rule rule, Map<String, Object> row) {
        Object open = row.get("alert_id");
        if (rule.breached() && open == null) {
            log.warn("[broker-test] account={} metric={} count={} threshold={} windowSeconds={} event=FIRED",
                accountId, rule.metric(), rule.count(), rule.threshold(), rule.windowSeconds(), QuantLinkLog.event("fin.control.system.broker_test_monitor"));
            return mapper.openAlert(accountId, rule.metric(), rule.threshold(), rule.windowSeconds(), rule.count()) > 0;
        }
        if (open != null) {
            long id = ((Number) open).longValue();
            if (!rule.breached()) mapper.resolveAlert(id);
            else if (rule.count() > number(row.get("peak_count"))) mapper.raisePeak(id, rule.count());
        }
        return false;
    }

    private void publish(List<Rule> rules, List<String> fired) {
        if (rules.equals(published)) return;
        published = rules;
        broadcaster.broadcast(WsJson.event("broker_test", WsJson.fields(
            "enabled", true, "accountId", accountId, "rules", rules, "fired", fired)));
    }

    public Status status() {
        if (!enabled()) return new Status(false, null, List.of());
        return new Status(true, accountId, mapper.rules(accountId).stream().map(BrokerTestMonitor::rule).toList());
    }

    public List<Map<String, Object>> alerts(int limit) {
        return enabled() ? mapper.alerts(accountId, Math.clamp(limit, 1, 1_000)) : List.of();
    }

    public Status update(String metric, int threshold, int windowSeconds, boolean enabled) {
        if (!enabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "broker test monitoring is off");
        }
        if (threshold < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "threshold must be at least 1");
        }
        if (windowSeconds < 1 || windowSeconds > MAX_WINDOW_SECONDS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "windowSeconds must be between 1 and " + MAX_WINDOW_SECONDS);
        }
        if (mapper.updateRule(metric, threshold, windowSeconds, enabled) == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unknown metric: " + metric);
        }
        evaluate();
        return status();
    }

    /** An order held back because the same one is already working. Never fails the order path. */
    public void duplicateOrder(String orderAccount, String strategyId, String instrumentId, String side,
                               double price, long clientOrderId) {
        if (!accountId.equals(orderAccount) || !enabled()) return;
        try {
            mapper.insertDuplicate(orderAccount, strategyId, instrumentId, side, price, clientOrderId);
        } catch (RuntimeException ex) {
            log.error("[broker-test] duplicate order not recorded clientOrderId={}", clientOrderId, QuantLinkLog.event("fin.control.system.broker_test_monitor"), ex);
        }
    }

    private static Rule rule(Map<String, Object> row) {
        int threshold = number(row.get("threshold"));
        int count = number(row.get("window_count"));
        boolean on = Boolean.TRUE.equals(row.get("enabled"));
        return new Rule(String.valueOf(row.get("metric")), threshold, number(row.get("window_seconds")), on, count,
            on && count >= threshold, row.get("updated_at"));
    }

    private static int number(Object value) {
        return ((Number) value).intValue();
    }
}
