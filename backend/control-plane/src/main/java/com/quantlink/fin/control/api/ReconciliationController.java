package com.quantlink.fin.control.api;

import com.quantlink.fin.recon.ReconciliationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/reconciliation")
public class ReconciliationController {
    public record VenueSnapshot(
        List<ReconciliationService.OrderRecord> orders,
        List<ReconciliationService.PositionRecord> positions,
        List<ReconciliationService.TradeRecord> trades,
        List<ReconciliationService.AccountRecord> accounts
    ) {
    }

    private final JdbcTemplate jdbc;
    private final ReconciliationService service = new ReconciliationService();

    public ReconciliationController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/local")
    public VenueSnapshot local() {
        return new VenueSnapshot(localOrders(), localPositions(), localTrades(), localAccounts());
    }

    @PostMapping("/compare")
    public Map<String, Object> compare(@RequestBody VenueSnapshot venue) {
        ReconciliationService.Report orders = service.compareOrders(localOrders(), venue.orders());
        ReconciliationService.Report positions = service.comparePositions(localPositions(), venue.positions());
        ReconciliationService.Report trades = service.compareTrades(localTrades(), venue.trades());
        ReconciliationService.Report accounts = service.compareAccounts(localAccounts(), venue.accounts());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("passed", orders.passed() && positions.passed()
            && trades.passed() && accounts.passed());
        out.put("orders", orders);
        out.put("positions", positions);
        out.put("trades", trades);
        out.put("accounts", accounts);
        return out;
    }

    private List<ReconciliationService.OrderRecord> localOrders() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT client_order_id, instrument_id, side, qty, filled_qty, status, price
            FROM orders ORDER BY client_order_id
            """);
        List<ReconciliationService.OrderRecord> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            out.add(new ReconciliationService.OrderRecord(
                ((Number) row.get("client_order_id")).longValue(),
                String.valueOf(row.get("instrument_id")),
                String.valueOf(row.get("side")),
                ((Number) row.get("qty")).intValue(),
                ((Number) row.get("filled_qty")).intValue(),
                String.valueOf(row.get("status")),
                ((Number) row.get("price")).doubleValue()
            ));
        }
        return out;
    }

    private List<ReconciliationService.TradeRecord> localTrades() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT trade_id, client_order_id, instrument_id, side, price, qty, fee
            FROM trades ORDER BY trade_id
            """);
        List<ReconciliationService.TradeRecord> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            out.add(new ReconciliationService.TradeRecord(
                String.valueOf(row.get("trade_id")),
                ((Number) row.get("client_order_id")).longValue(),
                String.valueOf(row.get("instrument_id")),
                String.valueOf(row.get("side")),
                ((Number) row.get("price")).doubleValue(),
                ((Number) row.get("qty")).intValue(),
                ((Number) row.get("fee")).doubleValue()
            ));
        }
        return out;
    }

    private List<ReconciliationService.AccountRecord> localAccounts() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT id, balance, available, margin
            FROM accounts ORDER BY id
            """);
        List<ReconciliationService.AccountRecord> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            out.add(new ReconciliationService.AccountRecord(
                String.valueOf(row.get("id")),
                ((Number) row.get("balance")).doubleValue(),
                ((Number) row.get("available")).doubleValue(),
                ((Number) row.get("margin")).doubleValue(),
                0
            ));
        }
        return out;
    }

    private List<ReconciliationService.PositionRecord> localPositions() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT instrument_id, long_qty, short_qty, avg_price
            FROM positions ORDER BY instrument_id
            """);
        List<ReconciliationService.PositionRecord> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            out.add(new ReconciliationService.PositionRecord(
                String.valueOf(row.get("instrument_id")),
                ((Number) row.get("long_qty")).intValue(),
                ((Number) row.get("short_qty")).intValue(),
                ((Number) row.get("avg_price")).doubleValue()
            ));
        }
        return out;
    }
}
