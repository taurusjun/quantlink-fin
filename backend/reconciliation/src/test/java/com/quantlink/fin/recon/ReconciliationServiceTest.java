package com.quantlink.fin.recon;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReconciliationServiceTest {
    private final ReconciliationService service = new ReconciliationService();

    @Test
    void identicalOrdersPass() {
        ReconciliationService.Report report = service.compareOrders(
            List.of(order(1, "au2612", "B", 2, 2, "FILLED", 918.42)),
            List.of(order(1, "au2612", "B", 2, 2, "FILLED", 918.42)));
        assertTrue(report.passed());
    }

    @Test
    void detectsMissingAndMismatchedOrders() {
        ReconciliationService.Report report = service.compareOrders(
            List.of(order(1, "au2612", "B", 2, 2, "FILLED", 918.42),
                order(2, "ag2612", "S", 1, 0, "OPEN", 7819.0)),
            List.of(order(1, "au2612", "B", 2, 1, "PARTIAL", 918.42),
                order(3, "au2612C920", "B", 1, 1, "FILLED", 15.8)));
        assertFalse(report.passed());
        assertEquals(4, report.differences().size());
        assertTrue(report.differences().stream().anyMatch(d ->
            d.type() == ReconciliationService.DifferenceType.MISSING_VENUE && d.key().equals("2")));
        assertTrue(report.differences().stream().anyMatch(d ->
            d.type() == ReconciliationService.DifferenceType.MISSING_OURS && d.key().equals("3")));
    }

    @Test
    void positionToleranceAndMismatch() {
        ReconciliationService.Report ok = service.comparePositions(
            List.of(new ReconciliationService.PositionRecord("au2612", 2, 0, 918.42)),
            List.of(new ReconciliationService.PositionRecord("au2612", 2, 0, 918.4200001)));
        assertTrue(ok.passed());

        ReconciliationService.Report bad = service.comparePositions(
            List.of(new ReconciliationService.PositionRecord("au2612", 2, 0, 918.42)),
            List.of(new ReconciliationService.PositionRecord("au2612", 3, 0, 918.42)));
        assertFalse(bad.passed());
        assertEquals("longQty", bad.differences().get(0).field());
    }

    private static ReconciliationService.OrderRecord order(long id, String instrument, String side,
                                                           int qty, int filled, String status, double price) {
        return new ReconciliationService.OrderRecord(id, instrument, side, qty, filled, status, price);
    }
    @Test
    void comparesTradesAndAccounts() {
        ReconciliationService.TradeRecord trade = new ReconciliationService.TradeRecord(
            "TR1", 1, "au2612", "B", 100.0, 2, 0.02);
        assertTrue(service.compareTrades(List.of(trade), List.of(trade)).passed());

        ReconciliationService.Report tradeDiff = service.compareTrades(
            List.of(trade),
            List.of(new ReconciliationService.TradeRecord("TR1", 1, "au2612", "B", 100.0, 3, 0.02)));
        assertFalse(tradeDiff.passed());
        assertEquals("qty", tradeDiff.differences().get(0).field());

        ReconciliationService.AccountRecord account = new ReconciliationService.AccountRecord(
            "TEST-001", 1_000_000, 800_000, 200_000, 10);
        assertTrue(service.compareAccounts(List.of(account), List.of(account)).passed());
        ReconciliationService.Report accountDiff = service.compareAccounts(
            List.of(account),
            List.of(new ReconciliationService.AccountRecord("TEST-001", 999_999, 800_000, 200_000, 10)));
        assertFalse(accountDiff.passed());
        assertEquals("balance", accountDiff.differences().get(0).field());
    }

}
