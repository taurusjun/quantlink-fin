package com.quantlink.fin.control.api;

import com.quantlink.fin.control.config.ApprovalGuard;
import com.quantlink.fin.control.config.RequestIdFilter;
import java.util.ArrayList;
import org.slf4j.MDC;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.execution.ExecutionOffsetPolicy;
import com.quantlink.fin.control.mapper.AccountRiskLimitMapper;
import com.quantlink.fin.control.mapper.InstrumentMarginMapper;
import com.quantlink.fin.control.mapper.InstrumentSessionMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.StrategyOrderMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.mapper.TradingMapper;
import com.quantlink.fin.control.market.MarketDataService;
import com.quantlink.fin.control.market.ReconciliationGateService;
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
    private final TradingCalendarService tradingCalendar;
    private final AccountRiskLimitMapper accountRiskLimits;
    private final StrategyOrderMapper strategyOrders;
    private final InstrumentSessionMapper sessionMapper;
    private final com.quantlink.fin.control.market.TradingSessionOverrideService sessionOverrides;
    private final InstrumentMarginMapper instrumentMargins;
    private final com.quantlink.fin.control.market.ScopedQuoteService scopedQuotes;
    private final ReconciliationGateService reconciliationGate;
    private final ApprovalGuard approvalGuard;
    private final AccountAccessService accountAccess;
    private final StrategyCenterMapper strategyCenter;
    private final boolean requireAccountLimits;

    public TradingController(TradingMapper mapper, AuditMapper auditMapper,
                             ManualOrderPublisher manualOrderPublisher,
                             TradingCalendarService tradingCalendar,
                             AccountRiskLimitMapper accountRiskLimits,
                             StrategyOrderMapper strategyOrders,
                             InstrumentSessionMapper sessionMapper,
                             com.quantlink.fin.control.market.TradingSessionOverrideService sessionOverrides,
                             InstrumentMarginMapper instrumentMargins,
                             com.quantlink.fin.control.market.ScopedQuoteService scopedQuotes,
                             ReconciliationGateService reconciliationGate,
                             ApprovalGuard approvalGuard,
                             AccountAccessService accountAccess,
                             StrategyCenterMapper strategyCenter,
                             @org.springframework.beans.factory.annotation.Value(
                                 "${qf.risk.require-account-limits:true}")
                             boolean requireAccountLimits) {
        this.mapper = mapper;
        this.auditMapper = auditMapper;
        this.manualOrderPublisher = manualOrderPublisher;
        this.tradingCalendar = tradingCalendar;
        this.accountRiskLimits = accountRiskLimits;
        this.strategyOrders = strategyOrders;
        this.sessionMapper = sessionMapper;
        this.sessionOverrides = sessionOverrides;
        this.instrumentMargins = instrumentMargins;
        this.scopedQuotes = scopedQuotes;
        this.reconciliationGate = reconciliationGate;
        this.approvalGuard = approvalGuard;
        this.accountAccess = accountAccess;
        this.strategyCenter = strategyCenter;
        this.requireAccountLimits = requireAccountLimits;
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
    @Transactional
    public Map<String, Object> createStrategy(@RequestBody StrategyRequest request, Principal principal) {
        String config = request.configJson() == null ? "{}" : request.configJson();
        try {
            StrategyConfigValidator.validate(request.strategyType(), config);
            StrategyIndicatorOwnership.validate(strategyCenter, request.name(), config);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        mapper.insertStrategy(request.name(), request.strategyType(),
            request.status() == null ? "DRAFT" : request.status(),
            request.version() == null ? "v0.1.0" : request.version(), config);
        strategyCenter.insertStrategyBook(request.name());
        strategyCenter.insertVersion(request.name(),
            request.version() == null ? "v0.1.0" : request.version(), config,
            null, principal == null ? "system" : principal.getName(), "initial version");
        audit(principal, "CREATE_STRATEGY", request.name(), Map.of("type", String.valueOf(request.strategyType())));
        return Map.of("id", request.name(), "status", request.status() == null ? "DRAFT" : request.status());
    }

    @PutMapping("/strategies/{id}")
    @Transactional
    public Map<String, Object> updateStrategy(@PathVariable String id,
                                               @RequestBody StrategyRequest request, Principal principal) {
        // A: the version snapshot is the effective config; the base column is
        // only a creation template. Reading the base here would revert a config
        // written through the version API on a name-only edit.
        Map<String, Object> existing = strategyCenter.findStrategy(id);
        if (existing == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        }
        boolean deployed = strategyCenter.listDeployments(id).stream().anyMatch(row -> {
            String state = String.valueOf(row.getOrDefault("actual_state",
                row.getOrDefault("status", ""))).toUpperCase();
            return List.of("ACTIVE", "SHADOW", "RUNNING", "DEPLOYING").contains(state);
        });
        if (deployed) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "strategy is deployed; create a new version instead of editing the live config");
        }
        String actor = principal == null ? "system" : principal.getName();
        String parent = String.valueOf(existing.getOrDefault("current_version",
            existing.getOrDefault("version", "v0.1.0")));
        String draftVersion = request.version() == null || request.version().isBlank()
            ? parent + "-draft-" + System.currentTimeMillis() : request.version().trim();
        String config = request.configJson() == null
            ? String.valueOf(existing.getOrDefault("config_json", "{}")) : request.configJson();
        String type = request.strategyType() == null || request.strategyType().isBlank()
            ? String.valueOf(existing.get("strategy_type")) : request.strategyType();
        try {
            StrategyConfigValidator.validate(type, config);
            StrategyIndicatorOwnership.validate(strategyCenter, id, config);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        strategyCenter.insertVersion(id, draftVersion, config, parent, actor, "edit draft");
        strategyCenter.setCurrentVersion(id, draftVersion);
        int updated = mapper.updateStrategy(id, request.name(), request.strategyType(),
            null, draftVersion, config);
        audit(principal, "UPDATE_STRATEGY_DRAFT", id,
            Map.of("version", draftVersion, "parentVersion", parent));
        return Map.of("id", id, "updated", updated, "version", draftVersion,
            "parentVersion", parent);
    }

    @PostMapping("/strategies/{id}/status")
    public Map<String, Object> strategyStatus(@PathVariable String id,
                                               @RequestBody StrategyStatusRequest request, Principal principal) {
        String status = request.status() == null ? "" : request.status().trim().toUpperCase();
        if (!List.of("DRAFT", "SHADOW", "ACTIVE", "PAUSED", "STOPPED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "status must be DRAFT, SHADOW, ACTIVE, PAUSED or STOPPED");
        }
        if (List.of("ACTIVE", "PAUSED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "use deployment activate/deactivate for ACTIVE/PAUSED");
        }
        int updated = mapper.updateStrategyStatus(id, status);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        }
        audit(principal, "STRATEGY_STATUS", id, Map.of("status", status));
        return Map.of("id", id, "status", status);
    }

    @PostMapping("/manual/orders/preview")
    public Map<String, Object> previewOrder(@RequestBody ManualOrderRequest request,
                                            Principal principal) {
        accountAccess.requireRead(principal == null ? null : principal.getName(), request.accountId());
        return validateOrder(request);
    }

    @PostMapping("/manual/orders")
    public Map<String, Object> manualOrder(@RequestBody ManualOrderRequest request,
                                           Principal principal,
                                           @org.springframework.web.bind.annotation.RequestHeader(
                                               value = "Idempotency-Key", required = false)
                                           String idempotencyKey,
                                           jakarta.servlet.http.HttpServletRequest http) {
        accountAccess.requireTrade(principal == null ? null : principal.getName(), request.accountId());
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Map<String, Object> existing = mapper.findOrderByRequestId(idempotencyKey.trim());
            if (existing != null) {
                return Map.of("clientOrderId", existing.get("client_order_id"),
                    "status", existing.get("status"), "filledQty", existing.get("filled_qty"),
                    "duplicate", true, "source", "manual");
            }
        }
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
        if (Boolean.TRUE.equals(preview.get("requiresConfirmation"))) {
            approvalGuard.require("MANUAL_ORDER", request.instrumentId(), http,
                principal == null ? "anonymous" : principal.getName());
        }
        String side = request.side() == null ? "" : request.side().toUpperCase();
        String offset = normalizeOffset(request.offset());
        String resolvedOffset = String.valueOf(preview.getOrDefault("resolvedOffset", offset));
        String venue = request.exchange() == null || request.exchange().isBlank()
            ? "SIMVENUE" : request.exchange().toUpperCase();
        if ("CTP".equals(venue)) {
            venue = "SIMNOW";
        } else if ("SIM".equals(venue)) {
            venue = "SIMVENUE";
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
        if (!manualOrderPublisher.connected()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "order Aeron bridge is not connected for " + venue);
        }
        List<Map<String, Object>> instrumentRows = mapper.findInstrument(request.instrumentId());
        if ("OPEN".equals(resolvedOffset) && !instrumentRows.isEmpty()
            && nearExpiry(instrumentRows.get(0))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "option near/after expiry: only CLOSE allowed: " + request.instrumentId());
        }
        Long nextId = mapper.nextClientOrderId();
        String requestId = idempotencyKey == null || idempotencyKey.isBlank()
            ? java.util.UUID.randomUUID().toString() : idempotencyKey.trim();
        String timeInForce = normalizeTimeInForce(request.timeInForce());
        try {
            mapper.insertManualOrder(nextId, request.accountId(), request.instrumentId(), side,
                resolvedOffset, request.price(), request.qty(), venue, requestId,
                timeInForce, "LIMIT", Boolean.TRUE.equals(request.reduceOnly()),
                tradingCalendar.tradingDayForNow().toString());
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            Map<String, Object> existing = mapper.findOrderByRequestId(requestId);
            if (existing != null) {
                return Map.of("clientOrderId", existing.get("client_order_id"),
                    "status", existing.get("status"), "duplicate", true, "source", "manual");
            }
            throw ex;
        }
        audit(principal, "MANUAL_ORDER", request.instrumentId(),
            Map.of("clientOrderId", nextId, "side", side, "requestedOffset", offset,
                "resolvedOffset", resolvedOffset, "price", request.price(), "qty", request.qty()));
        ManualOrderPublisher.Result published = manualOrderPublisher.publish(
            nextId, request.accountId(), request.instrumentId(),
            side, resolvedOffset, request.price(), request.qty(), timeInForce,
            requestId, "");
        String status = published.published() ? "NEW" : "SEND_FAILED";
        if (!published.published()) {
            mapper.updateOrderFill(nextId, status, 0);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clientOrderId", nextId);
        out.put("status", status);
        out.put("source", "manual");
        out.put("venue", venue);
        out.put("filledQty", 0);
        out.put("simEnabled", false);
        out.put("simAvgPrice", 0.0);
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

    private boolean sessionOpen(String instrumentId) {
        List<Map<String, Object>> sessions = sessionMapper.findSessions(instrumentId);
        if (sessions == null || sessions.isEmpty()) return true;
        java.time.ZoneId zone = java.time.ZoneId.of("Asia/Shanghai");
        java.time.LocalTime nowTime = java.time.LocalTime.now(zone);
        java.time.LocalDateTime now = java.time.LocalDateTime.now(zone);
        for (Map<String, Object> session : sessions) {
            java.time.LocalTime start = time(session.get("start_time"));
            java.time.LocalTime end = time(session.get("end_time"));
            if (start == null || end == null) continue;
            boolean overnight = !end.isAfter(start);
            boolean active = overnight
                ? (!nowTime.isBefore(start) || !nowTime.isAfter(end))
                : (!nowTime.isBefore(start) && !nowTime.isAfter(end));
            if (!active) continue;
            java.time.LocalDate sessionDate = overnight && !nowTime.isAfter(end)
                ? now.minusDays(1).toLocalDate() : now.toLocalDate();
            if (!sessionOverrides.allowed(instrumentId, sessionDate,
                String.valueOf(session.get("session_type")))) {
                continue;
            }
            java.time.LocalDateTime sessionEnd = java.time.LocalDateTime.of(
                sessionDate.plusDays(overnight ? 1 : 0), end);
            return now.isBefore(sessionEnd.minusMinutes(3));
        }
        return false;
    }

    private static java.time.LocalTime time(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return null;
        try {
            return java.time.LocalTime.parse(String.valueOf(value).substring(0, 5));
        } catch (RuntimeException ex) {
            return null;
        }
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
            if (!calendar.available() || !tradingCalendar.tradingDayAllowedNow()) {
                reasons.add("非交易日或交易日历不可用，禁止开仓");
            }
            if (!sessionOpen(request.instrumentId())) {
                reasons.add("当前不在交易时段或收盘平仓窗口");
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
        if ("OPEN".equals(resolvedOffset)) {
            String venue = request.exchange() == null || request.exchange().isBlank()
                ? "SIMVENUE" : request.exchange().trim().toUpperCase();
            String gateVenue = switch (venue) {
                case "SIM", "SIMLOCAL", "REPLAY" -> "SIMVENUE";
                case "SIMNOW" -> "SIMNOW";
                case "SHENGLI", "SIMSHENGLI" -> "SIMSHENGLI";
                default -> venue;
            };
            List<Map<String, Object>> venueRows = mapper.findVenue(gateVenue);
            String venueType = venueRows.isEmpty() ? "" :
                String.valueOf(venueRows.get(0).get("venue_type"));
            ReconciliationGateService.Result gate = reconciliationGate.check(
                null, request.accountId(), gateVenue, venueType);
            if (!gate.passed()) {
                reasons.add("对账未通过，禁止开仓：" + gate.reason());
            }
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
        String accountReduceOnly = mapper.findSystemState("reduce_only:account:" + request.accountId());
        if ("true".equalsIgnoreCase(accountReduceOnly)) reduceOnly = "true";
        if (reduceOnly == null) {
            throw new EmptyResultDataAccessException(1);
        }
        if ("true".equalsIgnoreCase(reduceOnly) && "OPEN".equals(resolvedOffset)) {
            reasons.add("系统处于只减仓模式，禁止开仓");
        }
        if ("OPEN".equals(resolvedOffset) && !accounts.isEmpty()) {
            String accountId = request.accountId();
            Map<String, Object> limit = accountRiskLimits.find(accountId);
            if (limit == null && requireAccountLimits) {
                reasons.add("账户风控限额未配置: " + accountId);
            }
            if (limit != null) {
                int maxOpen = accountRiskLimitsValue(limit.get("max_open_orders"));
                int maxTraded = accountRiskLimitsValue(limit.get("max_traded_qty"));
                int maxGross = accountRiskLimitsValue(limit.get("max_gross_position"));
                if (maxOpen > 0 && strategyOrders.countOpenOrdersByAccount(accountId) >= maxOpen) {
                    reasons.add("账户最大挂单数已达上限: " + maxOpen);
                }
                if (maxTraded > 0
                    && strategyOrders.tradedQtyByAccount(accountId,
                        tradingCalendar.tradingDayForNow().toString()) + request.qty() > maxTraded) {
                    reasons.add("账户当日最大成交手数已达上限: " + maxTraded);
                }
                if (maxGross > 0
                    && strategyOrders.grossPositionByAccount(accountId) + request.qty() > maxGross) {
                    reasons.add("账户最大总持仓已达上限: " + maxGross);
                }
            }
            double reference = 0;
            MarketDataService.Tick quote = scopedQuotes.forAccount(
                request.accountId(), request.instrumentId());
            if (quote != null) reference = quote.lastPrice();
            if (reference <= 0) {
                reasons.add("缺少最新行情，禁止开仓");
            } else {
                long age = System.currentTimeMillis() - quote.timestampMs();
                if (age > 5_000) {
                    reasons.add("行情已过期 " + age + "ms，禁止开仓");
                }
                double deviation = Math.abs(request.price() / reference - 1);
                if (deviation > 0.05) {
                    reasons.add("价格偏离最新价超过 5%: " + deviation);
                }
            }
        }
        double notional = request.price() * request.qty() * multiplier;
        double margin = 0;
        if ("OPEN".equals(resolvedOffset) && !accounts.isEmpty()) {
            Map<String, Object> rate = instrumentMargins.find(
                request.accountId(), request.instrumentId(), "SPECULATION");
            if (rate == null) {
                reasons.add("保证金费率未配置: " + request.instrumentId());
            } else {
                boolean longSide = "B".equals(side);
                double byMoney = number(rate.get(longSide
                    ? "long_margin_ratio_by_money" : "short_margin_ratio_by_money"));
                double byVolume = number(rate.get(longSide
                    ? "long_margin_ratio_by_volume" : "short_margin_ratio_by_volume"));
                margin = request.qty()
                    * (request.price() * multiplier * byMoney + byVolume);
            }
        }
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

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private static int accountRiskLimitsValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private void audit(Principal principal, String action, String target, Map<String, Object> payload) {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        auditMapper.insertWithRequest(principal == null ? "anonymous" : principal.getName(),
            action, target, toJson(payload),
            requestId == null || requestId.isBlank() ? "unknown" : requestId);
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
