package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.InstrumentFeeMapper;
import com.quantlink.fin.control.mapper.PairConfigMapper;
import com.quantlink.fin.control.mapper.StrategyDailyStateMapper;
import com.quantlink.fin.control.market.InstrumentSessionService;
import com.quantlink.fin.control.market.PairDailyStateService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class PairConfigController {
    private final PairConfigMapper pairConfigMapper;
    private final InstrumentFeeMapper feeMapper;
    private final StrategyDailyStateMapper dailyStateMapper;
    private final AuditMapper auditMapper;
    private final PairDailyStateService dailyStateService;
    private final CommonConfigStore commonConfigStore;
    private final InstrumentSessionService sessionService;
    private final com.quantlink.fin.control.market.TradingSessionOverrideService sessionOverrides;

    public PairConfigController(PairConfigMapper pairConfigMapper,
                                InstrumentFeeMapper feeMapper,
                                StrategyDailyStateMapper dailyStateMapper,
                                AuditMapper auditMapper,
                                PairDailyStateService dailyStateService,
                                CommonConfigStore commonConfigStore,
                                InstrumentSessionService sessionService,
                                com.quantlink.fin.control.market.TradingSessionOverrideService sessionOverrides) {
        this.pairConfigMapper = pairConfigMapper;
        this.feeMapper = feeMapper;
        this.dailyStateMapper = dailyStateMapper;
        this.auditMapper = auditMapper;
        this.dailyStateService = dailyStateService;
        this.commonConfigStore = commonConfigStore;
        this.sessionService = sessionService;
        this.sessionOverrides = sessionOverrides;
    }

    @GetMapping("/strategies/{id}/pair-config")
    public Map<String, Object> get(@PathVariable String id) {
        Map<String, Object> pair = pairConfigMapper.findPairConfig(id);
        if (pair == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "pair config not found: " + id);
        }
        Map<String, Object> out = new LinkedHashMap<>(pair);
        out.put("common", commonConfigStore.effective(id));
        out.put("dailyState", loadDailyState(id, null, null));
        out.put("fees", feesForStrategy(id, strategyAccount(id)));
        return out;
    }

    @PutMapping("/strategies/{id}/pair-config")
    public Map<String, Object> update(@PathVariable String id,
                                      @RequestBody Map<String, Object> body,
                                      Principal principal) {
        String leg1 = text(body, "leg1");
        String leg2 = text(body, "leg2");
        if (leg1.isBlank() || leg2.isBlank() || leg1.equals(leg2)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "leg1/leg2 must be different");
        }
        double ratio = number(body, "priceRatio", 1);
        double tick = number(body, "tickSize", 1);
        if (ratio <= 0 || tick <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "priceRatio/tickSize must be positive");
        }

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("strategyId", id);
        row.put("leg1", leg1);
        row.put("leg2", leg2);
        row.put("priceRatio", ratio);
        row.put("tickSize", tick);
        row.put("alpha", number(body, "alpha", 0.0000240672));
        row.put("avgSpreadAway", number(body, "avgSpreadAway", 60));
        row.put("entrySpread", number(body, "entrySpread", 0.2));
        row.put("exitSpread", number(body, "exitSpread", 0.1));
        row.put("removeSpread", number(body, "removeSpread", 0.1));
        row.put("maxPairPosition", integer(body, "maxPairPosition", 1));
        row.put("hedgeTimeoutMillis", integer(body, "hedgeTimeoutMillis", 5000));
        row.put("cooldownMillis", integer(body, "cooldownMillis", 3000));
        row.put("advancedJson", CommonConfigPayload.toJson(body.get("advanced")));
        pairConfigMapper.upsertPairConfig(row);
        pairConfigMapper.updateStrategyLegs(id, leg1, leg2);

        auditMapper.insert(principal == null ? "system" : principal.getName(),
            "PAIR_CONFIG_UPDATE", id,
            CommonConfigPayload.toJson(Map.of("leg1", leg1, "leg2", leg2)));
        return get(id);
    }

    @GetMapping("/strategies/{id}/daily-state")
    public Map<String, Object> dailyState(@PathVariable String id,
                                          @RequestParam(required = false) String version,
                                          @RequestParam(required = false) Long deploymentId) {
        return loadDailyState(id, version, deploymentId);
    }

    private Map<String, Object> loadDailyState(String id, String version, Long deploymentId) {
        Map<String, Object> row = dailyStateMapper.find(id, version, deploymentId);
        return row == null ? Map.of("strategyId", id) : row;
    }

    @PutMapping("/strategies/{id}/daily-state")
    public Map<String, Object> updateDailyState(@PathVariable String id,
                                                @RequestBody Map<String, Object> body) {
        String tradeDate = text(body, "tradeDate");
        if (tradeDate.isBlank()) tradeDate = LocalDate.now().toString();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("strategyId", id);
        row.put("tradeDate", tradeDate);
        row.put("avgPx", number(body, "avgPx", 0));
        row.put("ytd1", integer(body, "ytd1", 0));
        row.put("today1", integer(body, "today1", 0));
        row.put("ytd2", integer(body, "ytd2", 0));
        row.put("px1", number(body, "px1", 0));
        row.put("px2", number(body, "px2", 0));
        row.put("maxPnl", number(body, "maxPnl", 0));
        row.put("pnl", number(body, "pnl", 0));
        dailyStateMapper.upsert(row);
        return loadDailyState(id, null, null);
    }

    @PostMapping("/strategies/{id}/daily-state/snapshot")
    public Map<String, Object> snapshotDailyState(@PathVariable String id) {
        return dailyStateService.snapshot(id);
    }

    @GetMapping("/instrument-fees")
    public List<Map<String, Object>> fees() {
        return feeMapper.listAll();
    }

    @PostMapping("/instrument-fees/import")
    public Map<String, Object> importFees(@RequestBody List<Map<String, Object>> rows) {
        int count = 0;
        for (Map<String, Object> row : rows) {
            String instrument = firstText(row, "instrument", "instrumentId", "instrument_id");
            String account = firstText(row, "account", "accountId", "account_id");
            if (instrument.isBlank() || account.isBlank()) continue;
            if (feeMapper.countInstrument(instrument) == 0 || feeMapper.countAccount(account) == 0) {
                continue;
            }
            feeMapper.upsert(feeRow(account, instrument, row, true));
            count++;
        }
        return Map.of("imported", count);
    }

    @PutMapping("/instrument-fees/{accountId}/{instrumentId}")
    public Map<String, Object> updateFee(@PathVariable String accountId,
                                         @PathVariable String instrumentId,
                                         @RequestBody Map<String, Object> body) {
        feeMapper.upsert(feeRow(accountId, instrumentId, body, false));
        return Map.of("instrumentId", instrumentId, "updated", true);
    }

    @GetMapping("/strategy-runtime/pair")
    public Map<String, Object> runtime(@RequestParam String strategyId,
                                       @RequestParam String orsId,
                                       @RequestParam(required = false) String version,
                                       @RequestParam(required = false) Long deploymentId) {
        Map<String, Object> config = get(strategyId);
        Map<String, Object> ors = pairConfigMapper.findOrs(orsId);
        Map<String, Object> out = new LinkedHashMap<>();
        Object common = config.get("common");
        if (common instanceof Map<?, ?> commonMap) {
            commonMap.forEach((key, value) -> out.put(String.valueOf(key), value));
            // Runner consumes the common size under its legacy name.
            out.put("order_qty", commonMap.get("size"));
        }
        out.putAll(config);
        out.remove("common");
        out.put("leg1_tick_size", instrumentTick(String.valueOf(config.get("leg1"))));
        out.put("leg2_tick_size", instrumentTick(String.valueOf(config.get("leg2"))));
        java.time.LocalDate today = java.time.LocalDate.now(
            java.time.ZoneId.of("Asia/Shanghai"));
        out.put("leg1_sessions", sessionOverrides.effective(
            String.valueOf(config.get("leg1")), today));
        out.put("leg2_sessions", sessionOverrides.effective(
            String.valueOf(config.get("leg2")), today));
        out.put("strategyId", strategyId);
        out.put("orsId", orsId);
        out.put("dailyState", loadDailyState(strategyId, version, deploymentId));
        out.put("accountId", ors == null ? "" : ors.get("account_id"));
        return out;
    }

    private double instrumentTick(String instrumentId) {
        if (instrumentId == null || instrumentId.isBlank()) return 0;
        Double tick = pairConfigMapper.findInstrumentTickSize(instrumentId);
        return tick == null ? 0 : tick;
    }

    private List<Map<String, Object>> feesForStrategy(String strategyId, String accountId) {
        if (accountId == null || accountId.isBlank()) {
            return List.of();
        }
        return feeMapper.listForStrategy(strategyId, accountId);
    }

    private String strategyAccount(String strategyId) {
        String account = pairConfigMapper.findStrategyAccount(strategyId);
        return account == null ? "" : account;
    }

    private static Map<String, Object> feeRow(String accountId, String instrumentId,
                                              Map<String, Object> body, boolean snakeCase) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("accountId", accountId);
        row.put("instrumentId", instrumentId);
        row.put("exchange", text(body, "exchange"));
        double openMoney = number(body, snakeCase ? "fee_money_open" : "feeMoneyOpen",
            number(body, snakeCase ? "fee_money_buy" : "feeMoneyBuy", 0));
        double closeMoney = number(body, snakeCase ? "fee_money_close" : "feeMoneyClose",
            number(body, snakeCase ? "fee_money_sell" : "feeMoneySell", 0));
        double closeTodayMoney = number(body,
            snakeCase ? "fee_money_close_today" : "feeMoneyCloseToday", closeMoney);
        double openVolume = number(body, snakeCase ? "fee_volume_open" : "feeVolumeOpen",
            number(body, snakeCase ? "fee_volume_buy" : "feeVolumeBuy", 0));
        double closeVolume = number(body, snakeCase ? "fee_volume_close" : "feeVolumeClose",
            number(body, snakeCase ? "fee_volume_sell" : "feeVolumeSell", 0));
        double closeTodayVolume = number(body,
            snakeCase ? "fee_volume_close_today" : "feeVolumeCloseToday", closeVolume);
        // Keep the legacy buy/sell columns coherent for old read-only views;
        // execution uses the offset-aware columns below.
        row.put("feeMoneyBuy", openMoney);
        row.put("feeMoneySell", closeMoney);
        row.put("feeVolumeBuy", openVolume);
        row.put("feeVolumeSell", closeVolume);
        row.put("feeMoneyOpen", openMoney);
        row.put("feeMoneyClose", closeMoney);
        row.put("feeMoneyCloseToday", closeTodayMoney);
        row.put("feeVolumeOpen", openVolume);
        row.put("feeVolumeClose", closeVolume);
        row.put("feeVolumeCloseToday", closeTodayVolume);
        row.put("multiplier", number(body, "multiplier", 1));
        row.put("prevSettle", number(body, snakeCase ? "prev_settle" : "prevSettle", 0));
        return row;
    }

    private static String firstText(Map<String, Object> body, String... keys) {
        for (String key : keys) {
            String value = text(body, key);
            if (!value.isBlank()) return value;
        }
        return "";
    }

    private static String text(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static double number(Map<String, Object> body, String key, double fallback) {
        Object value = body.get(key);
        return value instanceof Number n ? n.doubleValue()
            : value == null || String.valueOf(value).isBlank() ? fallback
            : Double.parseDouble(String.valueOf(value));
    }

    private static int integer(Map<String, Object> body, String key, int fallback) {
        Object value = body.get(key);
        return value instanceof Number n ? n.intValue()
            : value == null || String.valueOf(value).isBlank() ? fallback
            : Integer.parseInt(String.valueOf(value));
    }
}
