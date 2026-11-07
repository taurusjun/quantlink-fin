package com.quantlink.fin.control.api;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.execution.ExecutionOffsetPolicy;
import com.quantlink.fin.control.market.SimExchangeService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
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
        String offset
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

    private final JdbcTemplate jdbc;
    private final ManualOrderPublisher manualOrderPublisher;
    private final SimExchangeService simExchange;

    public TradingController(JdbcTemplate jdbc, ManualOrderPublisher manualOrderPublisher,
                             SimExchangeService simExchange) {
        this.jdbc = jdbc;
        this.manualOrderPublisher = manualOrderPublisher;
        this.simExchange = simExchange;
    }

    @GetMapping("/deployments")
    public List<Map<String, Object>> deployments() {
        return jdbc.queryForList("""
            SELECT id, strategy_id, version, target, mode, status, created_at
            FROM deployments ORDER BY id DESC LIMIT 100
            """);
    }

    @PostMapping("/deployments")
    public Map<String, Object> deploy(@RequestBody DeploymentRequest request, Principal principal) {
        String mode = request.mode() == null || request.mode().isBlank() ? "SHADOW" : request.mode();
        String status = "ACTIVE".equalsIgnoreCase(mode) ? "ACTIVE" : "SHADOW";
        Long id = jdbc.queryForObject("""
            INSERT INTO deployments (strategy_id, version, target, mode, status)
            VALUES (?, ?, ?, ?, ?) RETURNING id
            """, Long.class, request.strategyId(), request.version(), request.target(), mode, status);
        audit(principal, "DEPLOY", request.strategyId(), Map.of("deploymentId", id, "mode", mode));
        return Map.of("id", id, "status", status, "strategyId", request.strategyId());
    }

    @GetMapping("/strategies/{id}")
    public Map<String, Object> strategy(@org.springframework.web.bind.annotation.PathVariable String id) {
        return jdbc.queryForMap("""
            SELECT id, name, strategy_type, status, version, config_json::text AS config_json, created_at
            FROM strategies WHERE id = ?
            """, id);
    }

    @PostMapping("/strategies")
    public Map<String, Object> createStrategy(@RequestBody StrategyRequest request, Principal principal) {
        jdbc.update("""
            INSERT INTO strategies (id, name, strategy_type, status, version, config_json)
            VALUES (?, ?, ?, ?, ?, ?::jsonb)
            """, request.name(), request.name(), request.strategyType(),
            request.status() == null ? "DRAFT" : request.status(),
            request.version() == null ? "v0.1.0" : request.version(),
            request.configJson() == null ? "{}" : request.configJson());
        audit(principal, "CREATE_STRATEGY", request.name(), Map.of("type", String.valueOf(request.strategyType())));
        return Map.of("id", request.name(), "status", request.status() == null ? "DRAFT" : request.status());
    }

    @org.springframework.web.bind.annotation.PutMapping("/strategies/{id}")
    public Map<String, Object> updateStrategy(@org.springframework.web.bind.annotation.PathVariable String id,
                                               @RequestBody StrategyRequest request, Principal principal) {
        int updated = jdbc.update("""
            UPDATE strategies
            SET name = COALESCE(?, name), strategy_type = COALESCE(?, strategy_type),
                status = COALESCE(?, status), version = COALESCE(?, version),
                config_json = COALESCE(?::jsonb, config_json)
            WHERE id = ?
            """, request.name(), request.strategyType(), request.status(), request.version(),
            request.configJson(), id);
        if (updated == 0) {
            throw new IllegalArgumentException("unknown strategy: " + id);
        }
        audit(principal, "UPDATE_STRATEGY", id, Map.of("status", String.valueOf(request.status())));
        return Map.of("id", id, "updated", updated);
    }

    @PostMapping("/strategies/{id}/status")
    public Map<String, Object> strategyStatus(@org.springframework.web.bind.annotation.PathVariable String id,
                                               @RequestBody StrategyStatusRequest request, Principal principal) {
        String status = request.status() == null ? "" : request.status().trim().toUpperCase();
        if (!List.of("DRAFT", "SHADOW", "ACTIVE", "PAUSED", "STOPPED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "status must be DRAFT, SHADOW, ACTIVE, PAUSED or STOPPED");
        }
        int updated = jdbc.update("UPDATE strategies SET status = ? WHERE id = ?", status, id);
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
        List<Map<String, Object>> venueRows = jdbc.queryForList("""
            SELECT venue_type, enabled FROM venue_configs WHERE id = ?
            """, venue);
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
        Long nextId = jdbc.queryForObject(
            "SELECT COALESCE(MAX(client_order_id), 900000000) + 1 FROM orders", Long.class);
        jdbc.update("""
            INSERT INTO orders (client_order_id, account_id, instrument_id, side, offset_flag,
                                price, qty, filled_qty, status, source, venue)
            VALUES (?, ?, ?, ?, ?, ?, ?, 0, 'NEW', 'manual', ?)
            """, nextId, request.accountId(), request.instrumentId(), side, resolvedOffset,
            request.price(), request.qty(), venue);
        audit(principal, "MANUAL_ORDER", request.instrumentId(),
            Map.of("clientOrderId", nextId, "side", side, "requestedOffset", offset,
                "resolvedOffset", resolvedOffset, "price", request.price(), "qty", request.qty()));
        boolean simVenue = "SIM".equals(venueType) || "REPLAY".equals(venue);
        SimExchangeService.Result simResult = simVenue
            ? simExchange.submit(request.accountId(), request.instrumentId(), side, request.price(), request.qty())
            : new SimExchangeService.Result(false, "SENT", 0, request.qty(), 0, java.util.List.of());
        String status = "NEW";
        int filledQty = 0;
        if (simResult.enabled()) {
            status = simResult.status();
            filledQty = simResult.filledQty();
            jdbc.update("UPDATE orders SET status = ?, filled_qty = ? WHERE client_order_id = ?",
                status, filledQty, nextId);
            int fillIndex = 0;
            for (SimExchangeService.FillView fill : simResult.fills()) {
                jdbc.update("""
                    INSERT INTO trades (trade_id, client_order_id, instrument_id, side, price, qty, fee)
                    VALUES (?, ?, ?, ?, ?, ?, 0)
                    """, "SIM-" + nextId + "-" + (++fillIndex), nextId,
                    request.instrumentId(), fill.side(), fill.price(), fill.qty());
            }
            var position = simExchange.position(request.accountId(), request.instrumentId());
            List<Map<String, Object>> existing = jdbc.queryForList("""
                SELECT COALESCE(today_long, 0) AS today_long, COALESCE(today_short, 0) AS today_short,
                       COALESCE(yesterday_long, 0) AS yesterday_long,
                       COALESCE(yesterday_short, 0) AS yesterday_short
                FROM positions WHERE account_id = ? AND instrument_id = ?
                """, request.accountId(), request.instrumentId());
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
            jdbc.update("""
                INSERT INTO positions (account_id, instrument_id, long_qty, short_qty,
                                       today_long, today_short, yesterday_long, yesterday_short,
                                       avg_price, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (account_id, instrument_id) DO UPDATE SET
                    long_qty = EXCLUDED.long_qty, short_qty = EXCLUDED.short_qty,
                    today_long = EXCLUDED.today_long, today_short = EXCLUDED.today_short,
                    yesterday_long = EXCLUDED.yesterday_long,
                    yesterday_short = EXCLUDED.yesterday_short,
                    avg_price = EXCLUDED.avg_price, updated_at = now()
                """, request.accountId(), request.instrumentId(), longQty, shortQty,
                todayLong, todayShort, yesterdayLong, yesterdayShort, position.avgPrice());
        }
        ManualOrderPublisher.Result published = simResult.enabled()
            ? new ManualOrderPublisher.Result(false, 0)
            : manualOrderPublisher.publish(nextId, request.accountId(), request.instrumentId(),
                side, resolvedOffset, request.price(), request.qty());
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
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

    private static String normalizeOffset(String value) {
        if (value == null || value.isBlank()) return "OPEN";
        String normalized = value.trim().toUpperCase();
        if (!List.of("OPEN", "CLOSE", "CLOSE_TODAY", "CLOSE_YESTERDAY").contains(normalized)) {
            return "INVALID";
        }
        return normalized;
    }

    private Map<String, Object> validateOrder(ManualOrderRequest request) {
        List<String> reasons = new java.util.ArrayList<>();
        List<String> warnings = new java.util.ArrayList<>();
        if (request.qty() <= 0 || request.price() <= 0) {
            reasons.add("价格和数量必须大于 0");
        }
        String side = request.side() == null ? "" : request.side().toUpperCase();
        if (!side.equals("B") && !side.equals("S")) {
            reasons.add("方向必须是 B 或 S");
        }
        String offset = normalizeOffset(request.offset());
        if ("INVALID".equals(offset)) {
            reasons.add("开平必须是 OPEN/CLOSE/CLOSE_TODAY/CLOSE_YESTERDAY");
        }
        List<Map<String, Object>> instruments = jdbc.queryForList("""
            SELECT id, exchange, tick_size, lot_size, multiplier, instrument_type, active
            FROM instruments WHERE id = ?
            """, request.instrumentId());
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
            List<Map<String, Object>> posRows = jdbc.queryForList("""
                SELECT COALESCE(today_long, 0) AS today_long,
                       COALESCE(today_short, 0) AS today_short,
                       COALESCE(yesterday_long, 0) AS yesterday_long,
                       COALESCE(yesterday_short, 0) AS yesterday_short
                FROM positions WHERE account_id = ? AND instrument_id = ?
                """, request.accountId(), request.instrumentId());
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
        List<Map<String, Object>> accounts = jdbc.queryForList(
            "SELECT id, available, active FROM accounts WHERE id = ?", request.accountId());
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
        String reduceOnly = jdbc.queryForObject(
            "SELECT value FROM system_state WHERE key = 'reduce_only'", String.class);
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
        Map<String, Object> out = new java.util.LinkedHashMap<>();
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
        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES (?, ?, ?, ?::jsonb)
            """, principal == null ? "anonymous" : principal.getName(), action, target,
            toJson(payload));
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
