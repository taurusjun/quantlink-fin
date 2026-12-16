package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.ApiMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.CarryDeskMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.mapper.StrategyDeploymentMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.control.market.TradingCalendarService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CarryDeskControllerTest {
    private static final String ID = "CARRY-AG-01";
    private static final String CONFIG = """
        {"carry":{"product":"AG","productName":"白银","autoQuote":false,"expiries":[
          {"expiry":2702,"underlyingId":"ag2702","pivotShiftVolPt":0.5,
           "contracts":{"ag2702C14000":{"thetaVolPt":0.3}}},
          {"expiry":2703,"underlyingId":"ag2703"}]}}
        """;
    /** One AG 2702 snapshot as the runner publishes it (wire format). */
    private static final String STATE = """
        {"strategyId":"CARRY-AG-01","orsId":"ors-simvenue-001","version":"v1","product":"AG",
         "productName":"白银","mode":"CONFIRM","drafts":[
           {"expiry":2702,"draftHash":"hash-1","movedCount":2,"movedContracts":["a","b"]}],
         "expiries":[{"expiry":2702,"underlyingId":"ag2702","expiryDate":"2027-01-24",
           "forwardMid":14000.0,"marketStatus":"OK","curveStatus":"OK","bandStatus":"OK",
           "openState":"PENDING_CONFIRM","blockReasons":[],"netDeltaLots":0.4,
           "buyOpportunities":2,"sellOpportunities":1,
           "contracts":[{"instrumentId":"ag2702C14000","code":"C14000","strike":14000.0,
             "bid":118.0,"bidQty":8,"ask":122.0,"askQty":5,"theo":130.0,
             "buyCap":124.0,"sellFloor":136.0,"tickSize":0.5,"opportunity":"BUY"}]}]}
        """;

    private final CarryDeskMapper mapper = mock(CarryDeskMapper.class);
    private final StrategyCenterMapper strategies = mock(StrategyCenterMapper.class);
    private final StrategyDeploymentMapper deployments = mock(StrategyDeploymentMapper.class);
    private final AccountAccessService access = mock(AccountAccessService.class);
    private final AuditMapper audit = mock(AuditMapper.class);
    private final TradingController trading = mock(TradingController.class);
    private final CarryDeskController controller = new CarryDeskController(mapper, strategies,
        deployments, access, audit, trading, mock(ApiMapper.class));

    private static Map<String, Object> strategy() {
        Map<String, Object> row = new HashMap<>();
        row.put("id", ID);
        row.put("name", "AG 白银波动率");
        row.put("strategy_type", "carry_vol");
        row.put("bound_account_id", "SIMVENUE-001");
        row.put("bound_counterparty_id", "SIMVENUE");
        row.put("bound_ors_id", "ors-simvenue-001");
        row.put("current_version", "v1");
        row.put("config_json", CONFIG);
        row.put("deployment_id", 7);
        row.put("actual_state", "RUNNING");
        return row;
    }

    private static Map<String, Object> draftRow() {
        Map<String, Object> row = new HashMap<>();
        row.put("expiry", 2702);
        row.put("draft_json", "{\"contracts\":{},\"pivotShiftVolPt\":0.7}");
        row.put("draft_hash", "stored-hash");
        row.put("updated_by", "test_admin");
        row.put("updated_at", new Timestamp(1_800_000_000_000L));
        return row;
    }

    private static Map<String, Object> stateRow() {
        Map<String, Object> row = new HashMap<>();
        row.put("strategy_id", ID);
        row.put("version", "v1");
        row.put("state_json", STATE);
        row.put("updated_at", new Timestamp(System.currentTimeMillis()));
        return row;
    }

    private static Authentication trader() {
        return new UsernamePasswordAuthenticationToken("test_admin", "n/a",
            List.of(new SimpleGrantedAuthority("ROLE_TRADER")));
    }

    private void runningStrategy() {
        when(strategies.findStrategy(ID)).thenReturn(strategy());
        when(mapper.findState(ID)).thenReturn(List.of(stateRow()));
    }

    @Test
    void overviewCountsWhatTheRunnerPublished() {
        Map<String, Object> other = new HashMap<>(strategy());
        other.put("id", "TEST-STRAT-PAIR-01");
        other.put("strategy_type", "futures_pair");
        when(strategies.listStrategies(null)).thenReturn(List.of(strategy(), other));
        when(strategies.userIsAdmin("test_admin")).thenReturn(1);
        when(mapper.listStates()).thenReturn(List.of(stateRow()));

        Map<String, Object> overview = controller.overview(trader());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) overview.get("rows");
        assertEquals(1, rows.size(), "the pair strategy is not on the desk");
        assertEquals(1, overview.get("products"));
        assertEquals(List.of("白银"), overview.get("productNames"));
        assertEquals(1, overview.get("expiries"));
        assertEquals(3, overview.get("pendingOpportunities"));
        assertEquals(0, overview.get("riskHints"));
        assertEquals("PENDING_CONFIRM", rows.get(0).get("openState"));
        assertEquals("ACTIVE", rows.get(0).get("deploymentState"));
        assertFalse((Boolean) rows.get(0).get("stale"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> opportunities =
            (List<Map<String, Object>>) overview.get("opportunities");
        assertEquals(1, opportunities.size());
        assertEquals("BUY", opportunities.get(0).get("side"));
        assertEquals(124.0, (Double) opportunities.get(0).get("limit"));
    }

    @Test
    void overviewCountsBlockedMonthsAsRisksWithoutOpportunities() {
        when(strategies.listStrategies(null)).thenReturn(List.of(strategy()));
        when(strategies.userIsAdmin("test_admin")).thenReturn(1);
        Map<String, Object> blocked = stateRow();
        blocked.put("state_json", STATE.replace("\"openState\":\"PENDING_CONFIRM\"",
                "\"openState\":\"BLOCKED\"").replace("\"blockReasons\":[]",
                "\"blockReasons\":[\"BAND_MISSING\"]")
            .replace("\"buyOpportunities\":2,\"sellOpportunities\":1",
                "\"buyOpportunities\":null,\"sellOpportunities\":null"));
        when(mapper.listStates()).thenReturn(List.of(blocked));

        Map<String, Object> overview = controller.overview(trader());

        assertEquals(0, overview.get("pendingOpportunities"), "blocked months add no opportunities");
        assertEquals(1, overview.get("riskHints"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> risks = (List<Map<String, Object>>) overview.get("risks");
        assertEquals(List.of("BAND_MISSING"), risks.get(0).get("blockReasons"));
    }

    @Test
    void detailReturnsTheSnapshotTheDraftAndTheMatchingPreview() {
        runningStrategy();
        when(strategies.userIsAdmin("test_admin")).thenReturn(1);
        when(mapper.listDrafts(ID)).thenReturn(List.of(draftRow()));
        when(strategies.listPositions(ID)).thenReturn(List.of());
        when(strategies.manualBookPositions(null)).thenReturn(List.of());
        when(mapper.deskOrders(eq(ID), anyString(), any(), anyInt())).thenReturn(List.of());
        when(mapper.deskTrades(anyString(), any(), anyInt())).thenReturn(List.of());

        Map<String, Object> detail = controller.detail(ID, 2702, trader());

        @SuppressWarnings("unchecked")
        Map<String, Object> expiry = (Map<String, Object>) detail.get("expiry");
        assertEquals("PENDING_CONFIRM", expiry.get("openState"));
        assertEquals(0.4, (Double) expiry.get("netDeltaLots"));
        assertFalse((Boolean) detail.get("stale"));
        @SuppressWarnings("unchecked")
        Map<String, Object> draft = (Map<String, Object>) detail.get("draft");
        assertEquals(0.7, (Double) draft.get("pivotShiftVolPt"));
        // The stored draft hash differs from the previewed one: the preview is not theirs.
        assertNull(detail.get("preview"));
        assertEquals(List.of("ag2702C14000"), detail.get("knownInstruments"));
        @SuppressWarnings("unchecked")
        Map<String, Object> strategy = (Map<String, Object>) detail.get("strategy");
        assertEquals(false, strategy.get("autoQuote"));
        assertEquals("ACTIVE", strategy.get("deploymentState"));
    }

    @Test
    void publishWritesANewVersionAndClearsTheDraft() {
        runningStrategy();
        Map<String, Object> draftRow = draftRow();
        draftRow.put("draft_hash", CarryParams.stored(2702,
            String.valueOf(draftRow.get("draft_json"))).hash());
        when(mapper.listDrafts(ID)).thenReturn(List.of(draftRow));
        when(strategies.listVersions(ID)).thenReturn(List.of(Map.of("version", "v1")));
        when(strategies.listDeployments(ID)).thenReturn(List.of(
            Map.of("deployment_id", 7, "generation", 3)));

        Map<String, Object> result = controller.publish(ID, 2702,
            Map.of("expectedVersion", "v1", "expectedDraftHash", draftRow.get("draft_hash")),
            trader());

        assertEquals("v2", result.get("version"));
        assertEquals(0.7, (Double) result.get("pivotShiftVolPt"));
        verify(strategies).insertVersion(eq(ID), eq("v2"),
            argThat(json -> json.contains("\"pivotShiftVolPt\":0.7")),
            eq("v1"), eq("test_admin"), anyString());
        verify(strategies).setCurrentVersion(ID, "v2");
        // The deployment follows the version without a new generation.
        verify(deployments).retargetVersion(eq(ID), eq("v2"), anyString());
        verify(deployments).insertHistory(eq(7L), eq("v2"), anyString(), eq(3L), eq("test_admin"));
        verify(mapper).deleteDraft(ID, 2702);
        verify(audit).insert(eq("test_admin"), eq("CARRY_PARAM_PUBLISH"), eq(ID), anyString());
        verify(trading, never()).manualOrder(any(), any(), any(), any());
    }

    @Test
    void publishRefusesStaleDraftsAndStaleVersions() {
        runningStrategy();
        when(mapper.listDrafts(ID)).thenReturn(List.of());
        ResponseStatusException noDraft = assertThrows(ResponseStatusException.class,
            () -> controller.publish(ID, 2702, Map.of(), trader()));
        assertEquals(409, noDraft.getStatusCode().value());
        assertTrue(noDraft.getReason().startsWith("NO_DRAFT"));

        when(mapper.listDrafts(ID)).thenReturn(List.of(draftRow()));
        ResponseStatusException staleVersion = assertThrows(ResponseStatusException.class,
            () -> controller.publish(ID, 2702, Map.of("expectedVersion", "v0.1.0"), trader()));
        assertTrue(staleVersion.getReason().startsWith("VERSION_CHANGED"));
        ResponseStatusException staleDraft = assertThrows(ResponseStatusException.class,
            () -> controller.publish(ID, 2702, Map.of("expectedDraftHash", "old"), trader()));
        assertTrue(staleDraft.getReason().startsWith("DRAFT_CHANGED"));
        verify(strategies, never()).insertVersion(anyString(), anyString(), anyString(),
            anyString(), anyString(), anyString());
    }

    @Test
    void resetGoesBackToTheModelCurve() {
        runningStrategy();
        when(strategies.listVersions(ID)).thenReturn(List.of());
        when(strategies.listDeployments(ID)).thenReturn(List.of());

        controller.reset(ID, 2702, Map.of("expectedVersion", "v1"), trader());

        verify(strategies).insertVersion(eq(ID), eq("v1"),
            argThat(json -> json.contains("\"pivotShiftVolPt\":0.0")
                && json.contains("\"contracts\":{}")),
            eq("v1"), eq("test_admin"), anyString());
        verify(mapper).deleteDraft(ID, 2702);
    }

    @Test
    void saveDraftValidatesAgainstTheExpirysContracts() {
        runningStrategy();
        Map<String, Object> body = Map.of(
            "pivotShiftVolPt", 0.7, "contracts", Map.of("ag2702C14000", Map.of("thetaVolPt", 0.3)));
        Map<String, Object> stored = draftRow();
        stored.put("draft_json", CarryParams.draft(2702, body, Set.of("ag2702C14000")).json());
        when(mapper.listDrafts(ID)).thenReturn(List.of(stored));

        Map<String, Object> saved = controller.saveDraft(ID, 2702, body, trader());
        @SuppressWarnings("unchecked")
        Map<String, Object> draft = (Map<String, Object>) saved.get("draft");
        assertEquals(0.7, (Double) draft.get("pivotShiftVolPt"));
        assertNull(saved.get("preview"), "the runner has not previewed it yet");
        verify(mapper).upsertDraft(eq(ID), eq(2702), anyString(), anyString(), eq("test_admin"));

        ResponseStatusException unknown = assertThrows(ResponseStatusException.class,
            () -> controller.saveDraft(ID, 2702, Map.of("contracts",
                Map.of("au2612C920", Map.of("thetaVolPt", 0.3))), trader()));
        assertEquals(400, unknown.getStatusCode().value());
    }

    @Test
    void ticketStaysInsideTheStrategyLimitsBeforeItReachesTheManualOrderPath() {
        runningStrategy();

        Map<String, Object> refused = controller.ticketPreview(ID, 2702,
            new CarryTicketGuard.Ticket("ag2702C14000", "B", 124.5, 1, "IOC", "v1", null), trader());
        assertEquals(false, refused.get("ok"));
        assertEquals("PRICE_OUT_OF_RANGE", refused.get("code"));
        verify(trading, never()).previewOrder(any(), any());

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class,
            () -> controller.ticket(ID, 2702,
                new CarryTicketGuard.Ticket("ag2702C14000", "B", 124.5, 1, "IOC", "v1", null),
                trader(), "key-1", null));
        assertEquals(409, conflict.getStatusCode().value());
        verify(trading, never()).manualOrder(any(), any(), any(), any());

        Map<String, Object> accepted = controller.ticketPreview(ID, 2702,
            new CarryTicketGuard.Ticket("ag2702C14000", "B", 122.0, 1, "IOC", "v1", 122.0), trader());
        assertEquals(true, accepted.get("ok"));
        assertEquals(124.0, (Double) accepted.get("limit"));
        verify(trading).previewOrder(argThat((TradingController.ManualOrderRequest order) ->
            "ag2702C14000".equals(order.instrumentId())
            && "B".equals(order.side()) && "IOC".equals(order.timeInForce())
            && "SIMVENUE".equals(order.exchange())), any());
    }

    @Test
    void nonCarryStrategiesAndForeignAccountsAreRefused() {
        when(strategies.userIsAdmin("test_admin")).thenReturn(1);
        Map<String, Object> pair = strategy();
        pair.put("strategy_type", "futures_pair");
        when(strategies.findStrategy(ID)).thenReturn(pair);
        ResponseStatusException notDesk = assertThrows(ResponseStatusException.class,
            () -> controller.detail(ID, 2702, trader()));
        assertEquals(404, notDesk.getStatusCode().value());

        org.mockito.Mockito.doThrow(new ResponseStatusException(
                org.springframework.http.HttpStatus.FORBIDDEN, "account permission denied"))
            .when(access).requireTrade("test_viewer", "SIMVENUE-001");
        org.mockito.Mockito.doThrow(new ResponseStatusException(
                org.springframework.http.HttpStatus.FORBIDDEN, "account permission denied"))
            .when(access).requireRead("test_viewer", "SIMVENUE-001");
        Authentication viewer = new UsernamePasswordAuthenticationToken("test_viewer", "n/a",
            List.of(new SimpleGrantedAuthority("ROLE_VIEWER")));
        when(strategies.findStrategy(ID)).thenReturn(strategy());
        assertThrows(ResponseStatusException.class,
            () -> controller.saveDraft(ID, 2702, Map.of("pivotShiftVolPt", 0.1), viewer));
        assertThrows(ResponseStatusException.class, () -> controller.detail(ID, 2702, viewer));
    }

    @Test
    void runnerRuntimeConfigFiltersBandsByProductAndExpiry() {
        when(strategies.findStrategy(ID)).thenReturn(strategy());
        when(mapper.listDrafts(ID)).thenReturn(List.of(draftRow()));
        when(mapper.listBands()).thenReturn(List.of(
            Map.of("product", "AG", "expiry", 2702, "asOf", "2026-12-05",
                "half_width_vol_pt", 1.2, "wing_half_width_vol_pt", 1.9, "sample_days", 12),
            Map.of("product", "AG", "expiry", 2706, "asOf", "2026-12-05",
                "half_width_vol_pt", 1.2, "wing_half_width_vol_pt", 1.9, "sample_days", 12),
            Map.of("product", "CU", "expiry", 2702, "asOf", "2026-12-05",
                "half_width_vol_pt", 1.6, "wing_half_width_vol_pt", 2.5, "sample_days", 12)));

        Map<String, Object> runtime = controller.runtime(ID);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = (List<Map<String, Object>>) runtime.get("bands");
        assertEquals(1, bands.size());
        assertEquals(2702, bands.get(0).get("expiry"));
        assertEquals(1.2, (Double) bands.get(0).get("halfWidthVolPt"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> drafts = (List<Map<String, Object>>) runtime.get("drafts");
        assertEquals(0.7, (Double) drafts.get(0).get("pivotShiftVolPt"));
    }

    @Test
    void stateEndpointStoresForwardsAndSamplesOnceAMinute() throws Exception {
        StrategyCenterMapper strategies = mock(StrategyCenterMapper.class);
        when(strategies.findStrategy(ID)).thenReturn(strategy());
        MarketDataBroadcaster broadcaster = mock(MarketDataBroadcaster.class);
        TradingCalendarService calendar = mock(TradingCalendarService.class);
        when(calendar.tradingDayForNow()).thenReturn(LocalDate.of(2026, 12, 5));
        CarryStateController states = new CarryStateController(mapper, strategies, broadcaster,
            calendar);
        Map<String, Object> body = new HashMap<>();
        body.put("strategyId", ID);
        body.put("orsId", "ors-simvenue-001");
        body.put("version", "v1");
        body.put("product", "AG");
        Map<String, Object> expiry = new HashMap<>();
        expiry.put("expiry", 2702);
        expiry.put("marketStatus", "OK");
        expiry.put("model", Map.of("atmVol", 0.25, "skew", -0.1));
        body.put("expiries", List.of(expiry));

        states.publish(body);
        states.publish(body);

        verify(mapper, times(2)).upsertState(eq(ID), eq("ors-simvenue-001"), eq("v1"), anyString());
        verify(mapper, times(1)).upsertSample(ID, 2702, "2026-12-05", "AG", 0.25, -0.1);
        verify(broadcaster, times(2)).broadcast(argThat((String json) ->
            json.contains("\"type\":\"carry_state\"") && json.contains("\"stale\":false")
                && json.contains("\"product\":\"AG\"")));
    }

    @Test
    void stateEndpointSkipsSamplesWhenTheTradingDayIsUnknown() {
        StrategyCenterMapper strategies = mock(StrategyCenterMapper.class);
        when(strategies.findStrategy(ID)).thenReturn(strategy());
        TradingCalendarService calendar = mock(TradingCalendarService.class);
        when(calendar.tradingDayForNow())
            .thenThrow(new IllegalStateException("calendar not loaded"))
            .thenReturn(LocalDate.of(2026, 12, 5));
        CarryStateController states = new CarryStateController(mapper, strategies,
            mock(MarketDataBroadcaster.class), calendar);
        Map<String, Object> body = new HashMap<>();
        body.put("strategyId", ID);
        body.put("orsId", "ors-simvenue-001");
        body.put("version", "v1");
        body.put("product", "AG");
        Map<String, Object> expiry = new HashMap<>();
        expiry.put("expiry", 2702);
        expiry.put("marketStatus", "OK");
        expiry.put("model", Map.of("atmVol", 0.25, "skew", -0.1));
        body.put("expiries", List.of(expiry));

        states.publish(body);
        // The state is still stored, but no sample is dated by the wall clock.
        verify(mapper, times(1)).upsertState(eq(ID), eq("ors-simvenue-001"), eq("v1"), anyString());
        verify(mapper, never()).upsertSample(anyString(), anyInt(), anyString(), anyString(),
            anyDouble(), anyDouble());

        // The skipped sample is retried on the next snapshot, not held back for a minute.
        states.publish(body);
        verify(mapper, times(1)).upsertSample(ID, 2702, "2026-12-05", "AG", 0.25, -0.1);
    }

    @Test
    void stateEndpointOnlyAcceptsCarryStrategies() {
        StrategyCenterMapper strategies = mock(StrategyCenterMapper.class);
        Map<String, Object> pair = strategy();
        pair.put("strategy_type", "futures_pair");
        when(strategies.findStrategy(ID)).thenReturn(pair);
        CarryStateController states = new CarryStateController(mapper, strategies,
            mock(MarketDataBroadcaster.class), mock(TradingCalendarService.class));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> states.publish(Map.of("strategyId", ID)));
        assertEquals(422, ex.getStatusCode().value());
        verify(mapper, never()).upsertState(anyString(), any(), any(), anyString());
    }
}
