package com.quantlink.fin.control.market;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.api.AccountAccessService;
import com.quantlink.fin.control.api.CommonConfigPayload;
import com.quantlink.fin.control.api.CommonConfigStore;
import com.quantlink.fin.control.config.RequestIdFilter;
import com.quantlink.fin.control.execution.ExecutionOffsetPolicy;
import com.quantlink.fin.control.mapper.AccountRiskLimitMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.InstrumentSessionMapper;
import com.quantlink.fin.control.indicator.IndicatorGateService;
import com.quantlink.fin.control.mapper.RiskThresholdMapper;
import com.quantlink.fin.control.mapper.StrategyOrderMapper;
import com.quantlink.fin.control.market.TradingCalendarService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Order entry used by standalone strategy processes. Strategies submit a
 * semantic order intent; this service resolves the active ORS/account, checks
 * risk, and routes to SimLocal or the CTP adapter exactly like manual orders.
 */
@Service
public class StrategyOrderService {
    private static final Logger LOG = LoggerFactory.getLogger(StrategyOrderService.class);
    public record Request(
        String strategyId,
        String orsId,
        String accountId,
        String instrumentId,
        String side,
        double price,
        int qty,
        String offset,
        String timeInForce,
        String signal
    ) {
    }

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final StrategyOrderMapper mapper;
    private final AccountRiskLimitMapper accountRiskLimits;
    private final AuditMapper auditMapper;
    private final InstrumentSessionMapper sessionMapper;
    private final TradingSessionOverrideService sessionOverrides;
    private final ManualOrderPublisher orderPublisher;
    private final CommonConfigStore commonConfigStore;
    private final StrategyRuntimeCache runtimeCache;
    private final StrategyPositionService strategyPositions;
    private final TradingCalendarService tradingCalendar;
    private final ReconciliationGateService reconciliationGate;
    private final IndicatorGateService indicatorGate;
    private final AccountAccessService accountAccess;
    private final RiskThresholdMapper riskThresholdMapper;
    private final boolean requireAccountLimits;

    public StrategyOrderService(StrategyOrderMapper mapper,
                                AccountRiskLimitMapper accountRiskLimits,
                                AuditMapper auditMapper,
                                InstrumentSessionMapper sessionMapper,
                                TradingSessionOverrideService sessionOverrides,
                                ManualOrderPublisher orderPublisher,
                                CommonConfigStore commonConfigStore,
                                StrategyRuntimeCache runtimeCache,
                                StrategyPositionService strategyPositions,
                                TradingCalendarService tradingCalendar,
                                ReconciliationGateService reconciliationGate,
                                IndicatorGateService indicatorGate,
                                AccountAccessService accountAccess,
                                RiskThresholdMapper riskThresholdMapper,
                                @org.springframework.beans.factory.annotation.Value(
                                    "${qf.risk.require-account-limits:true}")
                                boolean requireAccountLimits) {
        this.mapper = mapper;
        this.accountRiskLimits = accountRiskLimits;
        this.auditMapper = auditMapper;
        this.sessionMapper = sessionMapper;
        this.sessionOverrides = sessionOverrides;
        this.orderPublisher = orderPublisher;
        this.commonConfigStore = commonConfigStore;
        this.runtimeCache = runtimeCache;
        this.strategyPositions = strategyPositions;
        this.tradingCalendar = tradingCalendar;
        this.reconciliationGate = reconciliationGate;
        this.indicatorGate = indicatorGate;
        this.accountAccess = accountAccess;
        this.riskThresholdMapper = riskThresholdMapper;
        this.requireAccountLimits = requireAccountLimits;
    }

    public Map<String, Object> submit(Request request, Principal principal) {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId == null) requestId = "unknown";
        if (request.strategyId() == null || request.strategyId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "strategyId is required");
        }
        if (request.instrumentId() == null || request.instrumentId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "instrumentId is required");
        }
        if (request.qty() <= 0 || request.price() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "price and qty must be positive");
        }
        String side = request.side() == null ? "" : request.side().toUpperCase();
        if (!"B".equals(side) && !"S".equals(side)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "side must be B or S");
        }
        boolean emergencyFlatten = "EMERGENCY_FLATTEN".equalsIgnoreCase(request.signal());
        if (!mapper.strategyActive(request.strategyId()) && !emergencyFlatten) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "strategy is not ACTIVE: " + request.strategyId());
        }

        Map<String, Object> binding = mapper.findStrategyBinding(request.strategyId());
        if (binding == null || binding.get("bound_ors_id") == null
            || String.valueOf(binding.get("bound_ors_id")).isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "STRATEGY_NOT_BOUND: deploy the strategy before trading");
        }
        Map<String, Object> ors = resolveOrs(request, binding);
        String orsId = String.valueOf(ors.get("ors_id"));
        String accountId = String.valueOf(ors.get("account_id"));
        String venueId = String.valueOf(ors.get("venue_id"));
        String venueType = String.valueOf(ors.get("venue_type"));
        boolean simulatedVenue = "SIM".equalsIgnoreCase(venueType);
        if (request.accountId() != null && !request.accountId().isBlank()
            && !request.accountId().equals(accountId)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "account does not match active ORS: " + request.accountId() + " != " + accountId);
        }
        requireBoundContext(binding, ors);
        String actor = principal == null ? "runtime-runner" : principal.getName();
        if (!isServicePrincipal(actor)) {
            accountAccess.requireTrade(actor, accountId);
        }

        Map<String, Object> instrument = requireInstrument(request.instrumentId());
        String exchange = String.valueOf(instrument.get("exchange"));
        double tick = ((Number) instrument.get("tick_size")).doubleValue();
        int lot = ((Number) instrument.get("lot_size")).intValue();
        if (tick > 0) {
            double remainder = Math.abs(request.price() - Math.round(request.price() / tick) * tick);
            if (remainder > tick / 100.0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "price is not a multiple of tick size " + tick);
            }
        }
        if (lot > 0 && request.qty() % lot != 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "qty must be a multiple of lot size " + lot);
        }

        Map<String, Object> position = currentPosition(accountId, request.instrumentId());
        ExecutionOffsetPolicy.Resolution resolution = ExecutionOffsetPolicy.resolve(
            exchange, request.offset(), side, request.qty(),
            intValue(position.get("today_long")), intValue(position.get("today_short")),
            intValue(position.get("yesterday_long")), intValue(position.get("yesterday_short")));
        if ("OPEN".equals(resolution.offset())) {
            ReconciliationGateService.Result gate = reconciliationGate.check(
                request.strategyId(), accountId, venueId, venueType);
            if (!gate.passed()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "对账未通过，禁止开仓：" + gate.reason());
            }
            IndicatorGateService.Decision indicator =
                indicatorGate.canOpen(request.strategyId(), System.currentTimeMillis());
            if (!indicator.allowed()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "指标 gate 未通过，禁止开仓：" + indicator.reason());
            }
        }
        if (!resolution.allowed()) {
            List<Map<String, Object>> legs = splitClose(request, side, exchange, position);
            if (legs.size() > 1) {
                List<Map<String, Object>> executed = new ArrayList<>();
                for (Map<String, Object> leg : legs) {
                    executed.add(submit(new Request(request.strategyId(), request.orsId(),
                        request.accountId(), request.instrumentId(), request.side(),
                        request.price(), ((Number) leg.get("qty")).intValue(),
                        String.valueOf(leg.get("offset")), request.timeInForce(),
                        request.signal()), principal));
                }
                Map<String, Object> out = new LinkedHashMap<>(executed.get(0));
                out.put("clientOrderId", executed.get(0).get("clientOrderId"));
                out.put("clientOrderIds", executed.stream()
                    .map(row -> row.get("clientOrderId")).toList());
                out.put("legs", executed);
                out.put("split", true);
                return out;
            }
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, resolution.reason());
        }

        if (!"OPEN".equals(resolution.offset())) {
            int closeable = strategyPositions.closeable(request.strategyId(), accountId,
                request.instrumentId(), side, resolution.offset());
            if (request.qty() > closeable) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "STRATEGY_POSITION_INSUFFICIENT: requested=" + request.qty()
                        + " closeable=" + closeable);
            }
        }

        Map<String, Object> common = commonConfigStore.effective(request.strategyId());
        if ("OPEN".equals(resolution.offset()) && !simulatedVenue) {
            TradingCalendarService.Status calendar = tradingCalendar.status();
            if (!calendar.available() || !tradingCalendar.tradingDayAllowedNow()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "not a trading day or trading calendar unavailable: " + calendar.error());
            }
        }
        if ("OPEN".equals(resolution.offset()) && !simulatedVenue
            && !sessionOpen(request.instrumentId(), common)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "outside trading session or closeout window: " + request.instrumentId());
        }
        boolean opening = "OPEN".equals(resolution.offset());
        if (opening && nearExpiry(instrument)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "option near/after expiry: only CLOSE allowed: " + request.instrumentId());
        }
        if (opening) {
            int maxOpen = intConfig(common.get("max_open_orders"), 20);
            int maxPosition = configInt(request.strategyId(), "maxPosition", 20);
            int maxOrders = intConfig(common.get("max_orders"), 0);
            int maxTradedQty = intConfig(common.get("max_traded_qty"), 0);
            int maxSize = intConfig(common.get("max_size"), 0);
            int openOrders = mapper.countOpenOrders(request.strategyId());
            if (openOrders >= maxOpen) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "strategy max open orders reached: " + openOrders);
            }
            if (maxOrders > 0 && openOrders >= maxOrders) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "strategy max orders reached: " + maxOrders);
            }
            if (maxTradedQty > 0
                && mapper.tradedQty(request.strategyId(),
                    tradingCalendar.tradingDayForNow().toString()) + request.qty() > maxTradedQty) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "strategy max traded qty reached: " + maxTradedQty);
            }
            if (maxSize > 0 && request.qty() > maxSize) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "order qty exceeds MAX_SIZE: " + request.qty() + " > " + maxSize);
            }
            Map<String, Object> accountLimit = accountRiskLimits.find(accountId);
            if (accountLimit == null && requireAccountLimits) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "account risk limits are not configured: " + accountId);
            }
            if (accountLimit != null) {
                int accountMaxOpen = intConfig(accountLimit.get("max_open_orders"), 0);
                if (accountMaxOpen > 0
                    && mapper.countOpenOrdersByAccount(accountId) >= accountMaxOpen) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "account max open orders reached: " + accountMaxOpen);
                }
                int accountMaxTraded = intConfig(accountLimit.get("max_traded_qty"), 0);
                if (accountMaxTraded > 0
                    && mapper.tradedQtyByAccount(accountId,
                        tradingCalendar.tradingDayForNow().toString()) + request.qty() > accountMaxTraded) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "account max traded qty reached: " + accountMaxTraded);
                }
                int accountMaxGross = intConfig(accountLimit.get("max_gross_position"), 0);
                if (accountMaxGross > 0
                    && mapper.grossPositionByAccount(accountId) + request.qty() > accountMaxGross) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "account max gross position reached: " + accountMaxGross);
                }
            }
            int signedQty = "B".equals(side) ? request.qty() : -request.qty();
            int net = mapper.netTradedQty(request.strategyId());
            if (Math.abs(net + signedQty) > maxPosition) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "strategy max position reached: " + (net + signedQty));
            }

            double lossLimit = Math.max(Math.max(
                numberConfig(common.get("max_loss"), 0),
                numberConfig(common.get("stop_loss"), 0)),
                numberConfig(common.get("upnl_loss"), 0));
            if (lossLimit > 0) {
                // P0-03: the loss limit is evaluated against the Agent-published
                // PnL. Unknown PnL fails closed instead of being computed here.
                Map<String, Object> agentPnl = runtimeCache.pnl(request.strategyId());
                Object pnlValue = agentPnl == null ? null : agentPnl.get("pnl");
                if (!(pnlValue instanceof Number pnlNumber)) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "strategy PnL unavailable (NO_AGENT_DATA); refusing new risk");
                }
                double pnl = pnlNumber.doubleValue();
                if (pnl <= -lossLimit) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "strategy loss limit reached: " + pnl);
                }
            }
        }

        String reduceOnly = mapper.findSystemState("reduce_only");
        String accountReduceOnly = mapper.findSystemState("reduce_only:account:" + accountId);
        if ("true".equalsIgnoreCase(accountReduceOnly)) reduceOnly = "true";
        if ("true".equalsIgnoreCase(reduceOnly) && "OPEN".equals(resolution.offset())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "system is in reduce-only mode");
        }

        // Strategies may re-emit the same quote/hedge intent on every tick. Do
        // not create a second working order for the same strategy, instrument,
        // side and price; return the existing order instead.
        Map<String, Object> duplicate = mapper.findDuplicateOrder(
            request.strategyId(), request.instrumentId(), side, request.price());
        if (duplicate != null) {
            try {
                riskThresholdMapper.insertEvent("DUPLICATE_ORDER_COUNT", request.strategyId(),
                    request.instrumentId(), side, request.price(),
                    ((Number) duplicate.get("client_order_id")).longValue());
            } catch (RuntimeException ex) {
                LOG.warn("[risk-threshold] duplicate event not recorded: {}", ex.getMessage());
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("clientOrderId", duplicate.get("client_order_id"));
            out.put("strategyId", request.strategyId());
            out.put("orsId", orsId);
            out.put("accountId", accountId);
            out.put("venue", venueId);
            out.put("offset", resolution.offset());
            out.put("status", duplicate.get("status"));
            out.put("filledQty", duplicate.get("filled_qty"));
            out.put("duplicate", true);
            out.put("requestId", requestId);
            return out;
        }

        Long nextId = mapper.nextOrderId();
        Map<String, Object> orderRow = new LinkedHashMap<>();
        orderRow.put("clientOrderId", nextId);
        orderRow.put("accountId", accountId);
        orderRow.put("instrumentId", request.instrumentId());
        orderRow.put("side", side);
        orderRow.put("offsetFlag", resolution.offset());
        orderRow.put("price", request.price());
        orderRow.put("qty", request.qty());
        orderRow.put("venue", venueId);
        orderRow.put("strategyId", request.strategyId());
        orderRow.put("orsId", orsId);
        orderRow.put("requestId", requestId);
        orderRow.put("tradingDay", tradingCalendar.tradingDayForNow().toString());
        mapper.insertOrder(orderRow);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clientOrderId", nextId);
        out.put("strategyId", request.strategyId());
        out.put("orsId", orsId);
        out.put("accountId", accountId);
        out.put("venue", venueId);
        out.put("offset", resolution.offset());
        out.put("requestId", requestId);

        if (!orderPublisher.connected()) {
            mapper.updateOrderStatus(nextId, "SEND_FAILED", null);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "CTP Adapter Aeron bridge not connected for " + venueId);
        }
        ManualOrderPublisher.Result published = orderPublisher.publish(
            nextId, accountId, request.instrumentId(), side,
            resolution.offset(), request.price(), request.qty(),
            request.timeInForce(), requestId, request.strategyId());
        String status = published.published() ? "NEW" : "SEND_FAILED";
        mapper.updateOrderStatus(nextId, status, null);
        out.put("status", status);
        out.put("filledQty", 0);
        out.put("aeronPublished", published.published());

        auditMapper.insertWithRequest(principal == null ? "runtime-runner" : principal.getName(),
            "STRATEGY_ORDER", request.strategyId(),
            CommonConfigPayload.toJson(Map.of(
                "clientOrderId", nextId,
                "instrument", request.instrumentId(),
                "side", side,
                "signal", request.signal() == null ? "" : request.signal())),
            requestId);
        return out;
    }

    private List<Map<String, Object>> splitClose(Request request, String side,
                                                  String exchange,
                                                  Map<String, Object> position) {
        if (!"CLOSE".equalsIgnoreCase(request.offset())) return List.of();
        if (!"SHFE".equalsIgnoreCase(exchange) && !"INE".equalsIgnoreCase(exchange)) {
            return List.of();
        }
        int today = "B".equals(side)
            ? intValue(position.get("today_short")) : intValue(position.get("today_long"));
        int yesterday = "B".equals(side)
            ? intValue(position.get("yesterday_short")) : intValue(position.get("yesterday_long"));
        if (today <= 0 || yesterday <= 0 || request.qty() <= Math.max(today, yesterday)) {
            return List.of();
        }
        int total = today + yesterday;
        if (request.qty() > total) return List.of();
        int first = Math.min(today, request.qty());
        int second = request.qty() - first;
        if (second <= 0) return List.of();
        return List.of(
            Map.of("offset", "CLOSE_TODAY", "qty", first),
            Map.of("offset", "CLOSE_YESTERDAY", "qty", second));
    }

    private boolean sessionOpen(String instrumentId, Map<String, Object> common) {
        List<Map<String, Object>> sessions = sessionMapper.findSessions(instrumentId);
        if (sessions == null || sessions.isEmpty()) {
            return true;
        }
        LocalTime nowTime = LocalTime.now(ZONE);
        LocalDateTime now = LocalDateTime.now(ZONE);
        if (inDayBreak(nowTime)) return false;
        int closeoutMinutes = intConfig(common.get("closeout_before_end_minutes"), 3);
        for (Map<String, Object> session : sessions) {
            LocalTime start = time(session.get("start_time"));
            LocalTime end = time(session.get("end_time"));
            if (start == null || end == null) continue;
            boolean overnight = !end.isAfter(start);
            boolean active = overnight
                ? (!nowTime.isBefore(start) || !nowTime.isAfter(end))
                : (!nowTime.isBefore(start) && !nowTime.isAfter(end));
            if (!active) continue;
            LocalDate sessionDate = overnight && !nowTime.isAfter(end)
                ? LocalDate.now(ZONE).minusDays(1)
                : LocalDate.now(ZONE);
            if (!sessionOverrides.allowed(instrumentId, sessionDate,
                String.valueOf(session.get("session_type")))) {
                continue;
            }
            LocalDateTime sessionEnd = LocalDateTime.of(
                sessionDate.plusDays(overnight ? 1 : 0), end);
            return now.isBefore(sessionEnd.minusMinutes(closeoutMinutes));
        }
        return false;
    }

    private static boolean inDayBreak(LocalTime time) {
        return (!time.isBefore(LocalTime.of(10, 15)) && time.isBefore(LocalTime.of(10, 30)))
            || (!time.isBefore(LocalTime.of(11, 30)) && time.isBefore(LocalTime.of(13, 30)));
    }

    private static LocalTime time(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return null;
        try {
            String text = String.valueOf(value);
            return LocalTime.parse(text.substring(0, 5));
        } catch (Exception ex) {
            return null;
        }
    }

    private Map<String, Object> resolveOrs(Request request, Map<String, Object> binding) {
        Map<String, Object> ors;
        String boundOrs = String.valueOf(binding.get("bound_ors_id"));
        if (request.orsId() != null && !request.orsId().isBlank()) {
            ors = mapper.findRunningOrsById(request.orsId());
        } else if (request.accountId() != null && !request.accountId().isBlank()) {
            ors = mapper.findRunningOrsByAccount(request.accountId());
        } else {
            ors = mapper.findRunningOrsById(boundOrs);
        }
        if (ors == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "no RUNNING ORS for strategy order");
        }
        return ors;
    }

    /**
     * A strategy order may only go to its immutable first-deployment context.
     * Fork is the only route to another Agent/account/counterparty/ORS.
     */
    private static void requireBoundContext(Map<String, Object> binding,
                                            Map<String, Object> ors) {
        String[] fields = {"agent_id", "account_id", "venue_id", "ors_id"};
        String[] boundFields = {"bound_agent_id", "bound_account_id",
            "bound_counterparty_id", "bound_ors_id"};
        for (int i = 0; i < fields.length; i++) {
            String expected = binding.get(boundFields[i]) == null
                ? null : String.valueOf(binding.get(boundFields[i]));
            String actual = ors.get(fields[i]) == null ? null : String.valueOf(ors.get(fields[i]));
            if (expected != null && !expected.equals(actual)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "STRATEGY_BOUND_TO_CONTEXT: " + boundFields[i]
                        + " expected=" + expected + " actual=" + actual);
            }
        }
    }

    private static boolean isServicePrincipal(String name) {
        return name == null || name.isBlank()
            || name.equals("system")
            || name.startsWith("runtime-")
            || name.startsWith("agent-");
    }

    private static boolean nearExpiry(Map<String, Object> instrument) {
        if (!"OPTION".equals(String.valueOf(instrument.get("instrument_type")))) return false;
        Object expiryValue = instrument.get("expiry");
        if (!(expiryValue instanceof Number number)) return false;
        try {
            LocalDate end = java.time.YearMonth.of(
                number.intValue() / 100, number.intValue() % 100).atEndOfMonth();
            return !LocalDate.now(ZONE).isBefore(end.minusDays(3));
        } catch (Exception ex) {
            return false;
        }
    }

    private Map<String, Object> requireInstrument(String instrumentId) {
        Map<String, Object> instrument = mapper.findInstrument(instrumentId);
        if (instrument == null || !Boolean.TRUE.equals(instrument.get("active"))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "unknown or inactive instrument: " + instrumentId);
        }
        return instrument;
    }

    private Map<String, Object> currentPosition(String accountId, String instrumentId) {
        Map<String, Object> position = mapper.findPosition(accountId, instrumentId);
        if (position == null) {
            return Map.of("today_long", 0, "today_short", 0,
                "yesterday_long", 0, "yesterday_short", 0);
        }
        return position;
    }

    private static int intConfig(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static double numberConfig(Object value, double fallback) {
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    private int configInt(String strategyId, String key, int fallback) {
        try {
            Integer value = mapper.configInt(strategyId, key);
            return value == null ? fallback : value;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static int intValue(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }
}
