package com.quantlink.fin.control.api;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CarrySnapshotViewTest {
    private static final long NOW = 1_800_000_000_000L;

    private static Map<String, Object> contract(String id, String opportunity) {
        Map<String, Object> contract = new HashMap<>();
        contract.put("instrumentId", id);
        contract.put("code", id.substring(6));
        contract.put("ask", 122.0);
        contract.put("askQty", 5);
        contract.put("bid", 118.0);
        contract.put("bidQty", 8);
        contract.put("buyCap", 124.0);
        contract.put("sellFloor", 136.0);
        contract.put("tickSize", 0.5);
        contract.put("theo", 130.0);
        contract.put("opportunity", opportunity);
        return contract;
    }

    private static Map<String, Object> expiry(String openState) {
        Map<String, Object> expiry = new HashMap<>();
        expiry.put("expiry", 2702);
        expiry.put("underlyingId", "ag2702");
        expiry.put("expiryDate", "2027-01-24");
        expiry.put("curveStatus", "OK");
        expiry.put("bandStatus", "OK");
        expiry.put("openState", openState);
        expiry.put("blockReasons", List.of());
        expiry.put("netDeltaLots", 0.4);
        expiry.put("contracts", List.of(contract("ag2702C14000", "BUY"),
            contract("ag2702P14000", null)));
        return expiry;
    }

    private static Map<String, Object> stateRow(Map<String, Object> state, long updatedAt) {
        Map<String, Object> row = new HashMap<>();
        row.put("strategy_id", "CARRY-AG-01");
        row.put("version", state.get("version"));
        row.put("state_json", json(state));
        row.put("updated_at", new Timestamp(updatedAt));
        return row;
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
        new com.fasterxml.jackson.databind.ObjectMapper();

    /** The stored column is text, exactly as the state endpoint writes it. */
    private static String json(Map<String, Object> state) {
        try {
            return JSON.writeValueAsString(state);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Map<String, Object> strategy() {
        Map<String, Object> row = new HashMap<>();
        row.put("id", "CARRY-AG-01");
        row.put("strategy_type", "carry_vol");
        row.put("current_version", "v1");
        row.put("config_json", "{\"carry\":{\"product\":\"AG\",\"productName\":\"白银\","
            + "\"expiries\":[{\"expiry\":2702,\"underlyingId\":\"ag2702\"},"
            + "{\"expiry\":2703,\"underlyingId\":\"ag2703\"}]}}");
        row.put("deployment_id", 7);
        row.put("actual_state", "STOPPED");
        row.put("status", "INACTIVE");
        row.put("deployment_status", "BOUND");
        return row;
    }

    @Test
    void snapshotAgeDrivesStaleness() {
        Map<String, Object> state = new HashMap<>();
        state.put("version", "v18");
        state.put("product", "AG");
        state.put("productName", "白银");
        state.put("expiries", List.of(expiry("PENDING_CONFIRM")));

        CarrySnapshotView.Snapshot fresh = CarrySnapshotView.parse(stateRow(state, NOW - 800), NOW);
        assertFalse(fresh.stale());
        assertEquals(800, fresh.ageMs());
        assertEquals("v18", fresh.version());
        assertEquals(1, fresh.expiries().size());
        assertNotNull(fresh.expiry(2702));
        assertNull(fresh.expiry(2703));

        CarrySnapshotView.Snapshot old = CarrySnapshotView.parse(stateRow(state, NOW - 9_000), NOW);
        assertTrue(old.stale());
        assertNull(CarrySnapshotView.parse(null, NOW));
    }

    @Test
    void rowsWithoutARunnerComeFromTheConfig() {
        List<Map<String, Object>> rows = CarrySnapshotView.rows(strategy(), null);

        assertEquals(2, rows.size());
        assertEquals("NOT_RUNNING", rows.get(0).get("openState"));
        assertEquals(List.of("RUNNER_NOT_RUNNING"), rows.get(0).get("blockReasons"));
        assertEquals("AG", rows.get(0).get("product"));
        assertEquals("白银", rows.get(0).get("productName"));
        assertEquals("ag2703", rows.get(1).get("underlyingId"));
        assertFalse((Boolean) rows.get(0).get("stale"));
    }

    @Test
    void blockedMonthsHideTheirOpportunityCounts() {
        Map<String, Object> state = new HashMap<>();
        state.put("version", "v1");
        state.put("product", "AG");
        state.put("expiries", List.of(expiry("BLOCKED")));
        ((Map<String, Object>) ((List<?>) state.get("expiries")).get(0)).put("buyOpportunities", null);
        CarrySnapshotView.Snapshot snapshot = CarrySnapshotView.parse(stateRow(state, NOW), NOW);

        List<Map<String, Object>> rows = CarrySnapshotView.rows(strategy(), snapshot);
        Map<String, Object> row = rows.get(0);
        assertEquals(1, rows.size());
        assertEquals("BLOCKED", row.get("openState"));
        assertNull(row.get("buyOpportunities"), "a dash, never a zero");
        assertEquals(0.4, (Double) row.get("netDeltaLots"));
        assertEquals("INACTIVE", row.get("deploymentState"));
        assertEquals("2027-01-24", row.get("expiryDate"));
    }

    @Test
    void opportunitiesAreReadFromTheRunnerFlags() {
        List<Map<String, Object>> opportunities = CarrySnapshotView.opportunities(expiry("PENDING_CONFIRM"));

        assertEquals(1, opportunities.size());
        assertEquals("BUY", opportunities.get(0).get("side"));
        assertEquals(122.0, (Double) opportunities.get(0).get("price"));
        assertEquals(5, opportunities.get(0).get("qty"));
        assertEquals(124.0, (Double) opportunities.get(0).get("limit"));
        assertEquals("C14000", opportunities.get(0).get("code"));
        assertEquals(2, CarrySnapshotView.instruments(expiry("WATCHING")).size());
    }

    @Test
    void previewOnlyMatchesTheCurrentDraftHash() {
        Map<String, Object> state = new HashMap<>();
        Map<String, Object> preview = new HashMap<>();
        preview.put("expiry", 2702);
        preview.put("draftHash", "abc");
        preview.put("movedCount", 2);
        state.put("drafts", List.of(preview));
        state.put("expiries", List.of(expiry("WATCHING")));
        CarrySnapshotView.Snapshot snapshot = CarrySnapshotView.parse(stateRow(state, NOW), NOW);

        assertEquals(2, CarrySnapshotView.preview(snapshot, 2702, "abc").get("movedCount"));
        assertNull(CarrySnapshotView.preview(snapshot, 2702, "stale-hash"));
        assertNull(CarrySnapshotView.preview(snapshot, 2703, "abc"));
        assertNull(CarrySnapshotView.preview(null, 2702, "abc"));
    }

    @Test
    void ticketGuardReadsThePublishedLimits() {
        Map<String, Object> expiry = expiry("PENDING_CONFIRM");
        CarryTicketGuard.Ticket inRange = new CarryTicketGuard.Ticket("ag2702C14000", "B", 122.0,
            1, "IOC", "v18", 122.0);

        CarryTicketGuard.Decision ok = CarryTicketGuard.check(expiry, "v18", false, inRange);
        assertTrue(ok.ok());
        assertEquals(124.0, (Double) ok.detail().get("limit"));
        assertEquals(122.0, (Double) ok.detail().get("marketPrice"));

        assertEquals("PRICE_OUT_OF_RANGE", CarryTicketGuard.check(expiry, "v18", false,
            new CarryTicketGuard.Ticket("ag2702C14000", "B", 124.5, 1, "IOC", "v18", null)).code());
        assertEquals("PRICE_NOT_ALIGNED", CarryTicketGuard.check(expiry, "v18", false,
            new CarryTicketGuard.Ticket("ag2702C14000", "B", 122.2, 1, "IOC", "v18", null)).code());
        assertEquals("VERSION_CHANGED", CarryTicketGuard.check(expiry, "v19", false, inRange).code());
        assertEquals("QUOTE_MOVED", CarryTicketGuard.check(expiry, "v18", false,
            new CarryTicketGuard.Ticket("ag2702C14000", "B", 122.0, 1, "IOC", "v18", 121.5)).code());
        assertEquals("STATE_STALE", CarryTicketGuard.check(expiry, "v18", true, inRange).code());
        assertEquals("OPEN_BLOCKED", CarryTicketGuard.check(expiry("BLOCKED"), "v18", false,
            inRange).code());
        assertEquals("NO_OPPORTUNITY", CarryTicketGuard.check(expiry, "v18", false,
            new CarryTicketGuard.Ticket("ag2702C14000", "S", 136.0, 1, "IOC", "v18", null)).code());
        assertEquals("CONTRACT_NOT_FOUND", CarryTicketGuard.check(expiry, "v18", false,
            new CarryTicketGuard.Ticket("ag2702C99999", "B", 1, 1, "IOC", "v18", null)).code());
        assertEquals("STATE_MISSING", CarryTicketGuard.check(null, null, false, inRange).code());

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class,
            () -> {
                CarryTicketGuard.Decision decision = CarryTicketGuard.check(expiry, "v18", false,
                    new CarryTicketGuard.Ticket("ag2702C14000", "B", 999, 1, "IOC", "v18", null));
                throw CarryTicketGuard.conflict(decision);
            });
        assertEquals(409, conflict.getStatusCode().value());
        assertTrue(conflict.getReason().startsWith("PRICE_OUT_OF_RANGE: "));
    }
}
