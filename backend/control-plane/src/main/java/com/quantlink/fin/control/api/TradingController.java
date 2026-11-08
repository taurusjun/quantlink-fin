package com.quantlink.fin.control.api;
import java.util.ArrayList;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.execution.ExecutionOffsetPolicy;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.TradingMapper;
import com.quantlink.fin.control.market.SimExchangeService;
import com.quantlink.fin.control.market.TradingCalendarService;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class TradingController {
    public record DeploymentRequest(String strategyId, String version, String target, String mode) {
    }

    public record ManualOrderRequest(
        String accountId,
        String instrumentId,
        String side,
        double price,
        int qty,
        Boolean confirm,
        String exchange,
        String offset,
        String timeInForce,
        String orderType,
        Boolean reduceOnly
    ) {
    }

    public record StrategyRequest(
        String name,
        String strategyType,
        String status,
        String version,
        String configJson
    ) {
    }

    public record StrategyStatusRequest(String status) {
    }

    private static final String[] DEPLOYMENT_COLUMNS = {
        "id", "strategy_id", "version", "target", "mode", "status", "created_at"
    };
    private static final String[] STRATEGY_COLUMNS = {
        "id", "name", "strategy_type", "status", "version", "config_json", "created_at"
    };

    private final TradingMapper mapper;
    private final AuditMapper auditMapper;
    private final ManualOrderPublisher manualOrderPublisher;
    private final SimExchangeService simExchange;
    private final TradingCalendarService tradingCalendar;
    private final boolean simInprocess;

    public TradingController(TradingMapper mapper, AuditMapper auditMapper,
                             ManualOrderPublisher manualOrderPublisher,
                             SimExchangeService simExchange,
                             TradingCalendarService tradingCalendar,
                             @Value("${qf.sim.inprocess:false}") boolean simInprocess) {
        this.mapper = mapper;
        this.auditMapper = auditMapper;
        this.manualOrderPublisher = manualOrderPublisher;
        this.simExchange = simExchange;
        this.tradingCalendar = tradingCalendar;
        this.simInprocess = simInprocess;
    }

    @GetMapping("/deployments")
    public List<Map<String, Object>> deployments() {
        return withResponseColumns(mapper.listDeployments(), DEPLOYMENT_COLUMNS);
    }

    @PostMapping("/deployments")
    public Map<String, Object> deploy(@RequestBody DeploymentRequest request, Principal principal) {
        String mode = request.mode() == null || request.mode().isBlank() ? "SHADOW" : request.mode();
        String status = "ACTIVE".equalsIgnoreCase(mode) ? "ACTIVE" : "SHADOW";
        Long id = mapper.insertDeployment(request.strategyId(), request.version(),
            request.target(), mode, status);
        audit(principal, "DEPLOY", request.strategyId(), Map.of("deploymentId", id, "mode", mode));
        return Map.of("id", id, "status", status, "strategyId", request.strategyId());
    }

    @GetMapping("/strategies/{id}")
    public Map<String, Object> strategy(@PathVariable String id) {
        Map<String, Object> row = mapper.findStrategy(id);
        if (row == null) {
            throw new EmptyResultDataAccessException(1);
        }
        return withResponseColumns(row, STRATEGY_COLUMNS);
    }

    @PostMapping("/strategies")
    public Map<String, Object> createStrategy(@RequestBody StrategyRequest request, Principal principal) {
        mapper.insertStrategy(request.name(), request.strategyType(),
            request.status() == null ? "DRAFT" : request.status(),
            request.version() == null ? "v0.1.0" : request.version(),
            request.configJson() == null ? "{}" : request.configJson());
        audit(principal, "CREATE_STRATEGY", request.name(), Map.of("type", String.valueOf(request.strategyType())));
        return Map.of("id", request.name(), "status", request.status() == null ? "DRAFT" : request.status());
    }

    @PutMapping("/strategies/{id}")
    public Map<String, Object> updateStrategy(@PathVariable String id,
                                               @RequestBody StrategyRequest request, Principal principal) {
        int updated = mapper.updateStrategy(id, request.name(), request.strategyType(),
            request.status(), request.version(), request.configJson());
        if (updated == 0) {
            throw new IllegalArgumentException("unknown strategy: " + id);
        }
        audit(principal, "UPDATE_STRATEGY", id, Map.of("status", String.valueOf(request.status())));
        return Map.of("id", id, "updated", updated);
    }

    @PostMapping("/strategies/{id}/status")
    public Map<String, Object> strategyStatus(@PathVariable String id,
                                               @RequestBody StrategyStatusRequest request, Principal principal) {
        String status = request.status() == null ? "" : request.status().trim().toUpperCase();
        if (!List.of("DRAFT", "SHADOW", "ACTIVE", "PAUSED", "STOPPED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "status must be DRAFT, SHADOW, ACTIVE, PAUSED or STOPPED");
        }
        int updated = mapper.updateStrategyStatus(id, status);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        }
        audit(principal, "STRATEGY_STATUS", id, Map.of("status", status));
        return Map.of("id", id, "status", status);
    }

    @PostMapping("/manual/orders/preview")
    public Map<String, Object> previewOrder(@RequestBody ManualOrderRequest request) {
        return validateOrder(request);
    }

    @PostMapping("/manual/orders")
    public Map<String, Object> manualOrder(@RequestBody ManualOrderRequest request, Principal principal) {
        Map<String, Object> preview = validateOrder(request);
        if (!Boolean.TRUE.equals(preview.get("allowed"))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "risk rejected: " + preview.get("reasons"));
        }
        if (Boolean.TRUE.equals(preview.get("requiresConfirmation"))
            && !Boolean.TRUE.equals(request.confirm())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "confirmation required for notional " + preview.get("notional"));
        }
        String side = request.side() == null ? "" : request.side().toUpperCase();
        String offset = normalizeOffset(request.offset());
        String resolvedOffset = String.valueOf(preview.getOrDefault("resolvedOffset", offset));
        String venue = request.exchange() == null || request.exchange().isBlank()
            ? "SIMLOCAL" : request.exchange().toUpperCase();
        if ("CTP".equals(venue)) {
            venue = "SIMNOW";
        } else if ("SIM".equals(venue)) {
            venue = "SIMLOCAL";
        } else if ("SHENGLI".equals(venue)) {
            venue = "SIMSHENGLI";
        }
        List<Map<String, Object>> venueRows = mapper.findVenue(venue);
        if (venueRows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "unknown venue: " + venue);
        }
        String venueType = String.valueOf(venueRows.get(0).get("venue_type"));
        boolean venueEnabled = Boolean.TRUE.equals(venueRows.get(0).get("enabled"));
        if (!venueEnabled) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "venue is disabled: " + venue);
        }
        if ("CTP".equals(venueType) && !manualOrderPublisher.connected()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "C++ CTP Adapter Aeron bridge not connected");
        }
        List<Map<String, Object>> instrumentRows = mapper.findInstrument(request.instrumentId());
        if ("OPEN".equals(resolvedOffset) && !instrumentRows.isEmpty()
            && nearExpiry(instrumentRows.get(0))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "option near/after expiry: only CLOSE allowed: " + request.instrumentId());
        }
        Long nextId = mapper.nextClientOrderId();
        String requestId = java.util.UUID.randomUUID().toString();
        String timeInForce = normalizeTimeInForce(request.timeInForce());
        mapper.insertManualOrder(nextId, request.accountId(), request.instrumentId(), side,
            resolvedOffset, request.price(), request.qty(), venue, requestId,
            timeInForce, "LIMIT", Boolean.TRUE.equals(request.reduceOnly()));
        audit(principal, "MANUAL_ORDER", request.instrumentId(),
            Map.of("clientOrderId", nextId, "side", side, "requestedOffset", offset,
                "resolvedOffset", resolvedOffset, "price", request.price(), "qty", request.qty()));
        boolean simVenue = ("SIM".equals(venueType) || "REPLAY".equals(venue)) && simInprocess;
        SimExchangeService.Result simResult = simVenue
            ? simExchange.submit(request.accountId(), request.instrumentId(), side, request.price(), request.qty())
            : new SimExchangeService.Result(false, "SENT", 0, request.qty(), 0, List.of());
        String status = "NEW";
        int filledQty = 0;
        if (simResult.enabled()) {
            status = simResult.status();
            filledQty = simResult.filledQty();
            mapper.updateOrderFill(nextId, status, filledQty);
            int fillIndex = 0;
            for (SimExchangeService.FillView fill : simResult.fills()) {
                mapper.insertTrade("SIM-" + nextId + "-" + (++fillIndex), nextId,
                    request.instrumentId(), fill.side(), fill.price(), fill.qty());
            }
            var position = simExchange.position(request.accountId(), request.instrumentId());
            List<Map<String, Object>> existing = mapper.findPositionState(
                request.accountId(), request.instrumentId());
            int todayLong = existing.isEmpty() ? 0 : ((Number) existing.get(0).get("today_long")).intValue();
            int todayShort = existing.isEmpty() ? 0 : ((Number) existing.get(0).get("today_short")).intValue();
            int yesterdayLong = existing.isEmpty() ? 0 : ((Number) existing.get(0).get("yesterday_long")).intValue();
            int yesterdayShort = existing.isEmpty() ? 0 : ((Number) existing.get(0).get("yesterday_short")).intValue();
            int remaining = filledQty;
            if ("B".equals(side)) {
                if ("OPEN".equals(resolvedOffset)) {
                    todayLong += filledQty;
                } else if ("CLOSE_TODAY".equals(resolvedOffset)) {
                    todayShort = Math.max(0, todayShort - filledQty);
                } else if ("CLOSE_YESTERDAY".equals(resolvedOffset)) {
                    yesterdayShort = Math.max(0, yesterdayShort - filledQty);
                } else {
                    int closeToday = Math.min(remaining, todayShort);
                    todayShort -= closeToday;
                    remaining -= closeToday;
                    yesterdayShort = Math.max(0, yesterdayShort - remaining);
                }
            } else {
                if ("OPEN".equals(resolvedOffset)) {
                    todayShort += filledQty;
                } else if ("CLOSE_TODAY".equals(resolvedOffset)) {
                    todayLong = Math.max(0, todayLong - filledQty);
                } else if ("CLOSE_YESTERDAY".equals(resolvedOffset)) {
                    yesterdayLong = Math.max(0, yesterdayLong - filledQty);
                } else {
                    int closeToday = Math.min(remaining, todayLong);
                    todayLong -= closeToday;
                    remaining -= closeToday;
                    yesterdayLong = Math.max(0, yesterdayLong - remaining);
                }
            }
            int longQty = todayLong + yesterdayLong;
            int shortQty = todayShort + yesterdayShort;
            mapper.upsertPosition(request.accountId(), request.instrumentId(), longQty, shortQty,
                todayLong, todayShort, yesterdayLong, yesterdayShort, position.avgPrice());
        }
        ManualOrderPublisher.Result published = simResult.enabled()
            ? new ManualOrderPublisher.Result(false, 0)
            : manualOrderPublisher.publish(nextId, request.accountId(), request.instrumentId(),
                side, resolvedOffset, request.price(), request.qty(), timeInForce,
                requestId, "");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clientOrderId", nextId);
        out.put("status", status);
        out.put("source", "manual");
        out.put("venue", venue);
        out.put("filledQty", filledQty);
        out.put("simEnabled", simResult.enabled());
        out.put("simAvgPrice", simResult.avgPrice());
        out.put("aeronPublished", published.published());
        out.put("aeronPosition", published.position());
        return out;
    }

    private static boolean nearExpiry(Map<String, Object> instrument) {
        if (!"OPTION".equals(String.valueOf(instrument.get("instrument_type")))) return false;
        Object expiryValue = instrument.get("expiry");
        if (!(expiryValue instanceof Number number)) return false;
        try {
            java.time.LocalDate end = java.time.YearMonth.of(
                number.intValue() / 100, number.intValue() % 100).atEndOfMonth();
            return !java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
                .isBefore(end.minusDays(3));
        } catch (Exception ex) {
            return false;
        }
    }

    private static String normalizeTimeInForce(String value) {
        if (value == null || value.isBlank()) return "DAY";
        String normalized = value.trim().toUpperCase();
        if (!List.of("DAY", "FAK", "FOK", "IOC").contains(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "timeInForce must be DAY, FAK, FOK or IOC");
        }
        return normalized;
    }

    private static boolean isSimulatedVenue(String exchange) {
        if (exchange == null) return true;
        String value = exchange.trim().toUpperCase();
        return value.isBlank() || "SIM".equals(value) || "SIMLOCAL".equals(value)
            || "SIMVENUE".equals(value) || "REPLAY".equals(value);
    }

    private static String normalizeOffset(String value) {
        if (value == null || value.isBlank()) return "OPEN";
        String normalized = value.trim().toUpperCase();
        if (!List.of("OPEN", "CLOSE", "CLOSE_TODAY", "CLOSE_YESTERDAY").contains(normalized)) {
            return "INVALID";
        }
        return normalized;
    }

    private Map<String, Object> validateOrder(ManualOrderRequest request) {
        List<String> reasons = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (request.qty() <= 0 || request.price() <= 0) {
            reasons.add("价格和数量必须大于 0");
        }
        String side = request.side() == null ? "" : request.side().toUpperCase();
        if (!side.equals("B") && !side.equals("S")) {
            reasons.add("方向必须是 B 或 S");
        }
        String requestedTif = request.timeInForce() == null ? "DAY"
            : request.timeInForce().trim().toUpperCase();
        if (!List.of("DAY", "FAK", "FOK", "IOC").contains(requestedTif)) {
            reasons.add("TIF 必须是 DAY/FAK/FOK/IOC");
        }
        if (request.orderType() != null && !"LIMIT".equalsIgnoreCase(request.orderType())) {
            reasons.add("当前仅支持 LIMIT 订单");
        }
        String offset = normalizeOffset(request.offset());
        if ("INVALID".equals(offset)) {
            reasons.add("开平必须是 OPEN/CLOSE/CLOSE_TODAY/CLOSE_YESTERDAY");
        }
        if ("OPEN".equals(offset) && !isSimulatedVenue(request.exchange())) {
            TradingCalendarService.Status calendar = tradingCalendar.status();
            if (!calendar.available() || !calendar.todayTradingDay()) {
                reasons.add("非交易日或交易日历不可用，禁止开仓");
            }
        }
        List<Map<String, Object>> instruments = mapper.findInstrument(request.instrumentId());
        if (instruments.isEmpty()) {
            reasons.add("合约不存在: " + request.instrumentId());
        }
        double tick = 0.02;
        int lot = 1;
        int multiplier = 1;
        String instrumentType = "FUTURE";
        String exchange = "";
        if (!instruments.isEmpty()) {
            Map<String, Object> instrument = instruments.get(0);
            if (!Boolean.TRUE.equals(instrument.get("active"))) {
                reasons.add("合约已停用");
            }
            tick = ((Number) instrument.get("tick_size")).doubleValue();
            lot = ((Number) instrument.get("lot_size")).intValue();
            multiplier = ((Number) instrument.get("multiplier")).intValue();
            instrumentType = String.valueOf(instrument.get("instrument_type"));
            exchange = String.valueOf(instrument.get("exchange"));
        }
        int todayLong = 0;
        int todayShort = 0;
        int yesterdayLong = 0;
        int yesterdayShort = 0;
        if (!instruments.isEmpty()) {
            List<Map<String, Object>> posRows = mapper.findPositionState(
                request.accountId(), request.instrumentId());
            if (!posRows.isEmpty()) {
                Map<String, Object> pos = posRows.get(0);
                todayLong = ((Number) pos.get("today_long")).intValue();
                todayShort = ((Number) pos.get("today_short")).intValue();
                yesterdayLong = ((Number) pos.get("yesterday_long")).intValue();
                yesterdayShort = ((Number) pos.get("yesterday_short")).intValue();
            }
        }
        ExecutionOffsetPolicy.Resolution resolution = ExecutionOffsetPolicy.resolve(
            exchange, offset, side, request.qty(), todayLong, todayShort, yesterdayLong, yesterdayShort);
        String resolvedOffset = resolution.offset();
        if (!resolution.allowed()) {
            reasons.add(resolution.reason());
        }
        if (tick > 0 && request.price() > 0) {
            double remainder = Math.abs(request.price() - Math.round(request.price() / tick) * tick);
            if (remainder > tick / 100.0) {
                reasons.add("价格不是最小变动价位 " + tick + " 的整数倍");
            }
        }
        if (lot > 0 && request.qty() % lot != 0) {
            reasons.add("数量必须是 " + lot + " 的整数倍");
        }
        if (request.qty() > 100) {
            reasons.add("单笔数量超过 100 手上限");
        }
        List<Map<String, Object>> accounts = mapper.findAccount(request.accountId());
        double available = 0;
        if (accounts.isEmpty()) {
            reasons.add("账户不存在: " + request.accountId());
        } else {
            Map<String, Object> account = accounts.get(0);
            if (!Boolean.TRUE.equals(account.get("active"))) {
                reasons.add("账户已停用");
            }
            available = ((Number) account.get("available")).doubleValue();
        }
        String reduceOnly = mapper.findSystemState("reduce_only");
        if (reduceOnly == null) {
            throw new EmptyResultDataAccessException(1);
        }
        if ("true".equalsIgnoreCase(reduceOnly) && "OPEN".equals(resolvedOffset)) {
            reasons.add("系统处于只减仓模式，禁止开仓");
        }
        double notional = request.price() * request.qty() * multiplier;
        double margin = notional * 0.10;
        if (margin > available) {
            reasons.add("可用资金不足: 需要保证金 " + margin + "，可用 " + available);
        }
        boolean requiresConfirmation = notional >= 50_000;
        if (requiresConfirmation) {
            warnings.add("名义金额 " + notional + " 超过 5 万，需要二次确认");
        }
        if (notional >= 500_000) {
            warnings.add("大额手工单：建议拆分或使用算法执行");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("allowed", reasons.isEmpty());
        out.put("reasons", reasons);
        out.put("warnings", warnings);
        out.put("requiresConfirmation", requiresConfirmation);
        out.put("notional", notional);
        out.put("margin", margin);
        out.put("available", available);
        out.put("instrumentType", instrumentType);
        out.put("tickSize", tick);
        out.put("lotSize", lot);
        out.put("multiplier", multiplier);
        out.put("reduceOnly", "true".equalsIgnoreCase(reduceOnly));
        out.put("offset", offset);
        out.put("resolvedOffset", resolvedOffset);
        out.put("exchange", exchange);
        return out;
    }

    private void audit(Principal principal, String action, String target, Map<String, Object> payload) {
        auditMapper.insert(principal == null ? "anonymous" : principal.getName(), action, target,
            toJson(payload));
    }

    /**
     * MyBatis omits columns whose value is NULL from Map results, while the previous
     * JDBC row mapping included them. Rebuild each row with the complete column set so
     * the JSON shape stays identical.
     */
    private static List<Map<String, Object>> withResponseColumns(List<Map<String, Object>> rows,
                                                                 String... columns) {
        return rows.stream().map(row -> withResponseColumns(row, columns)).toList();
    }

    private static Map<String, Object> withResponseColumns(Map<String, Object> row,
                                                           String... columns) {
        Map<String, Object> ordered = new LinkedHashMap<>();
        for (String column : columns) {
            ordered.put(column, row.get(column));
        }
        return ordered;
    }

    private static String toJson(Map<String, Object> payload) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(entry.getKey()).append("\":");
            Object value = entry.getValue();
            if (value instanceof Number || value instanceof Boolean) {
                sb.append(value);
            } else {
                sb.append('"').append(String.valueOf(value).replace("\"", "\\\"")).append('"');
            }
        }
        return sb.append('}').toString();
    }
}
