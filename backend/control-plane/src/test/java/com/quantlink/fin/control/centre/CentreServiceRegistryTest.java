package com.quantlink.fin.control.centre;

import com.quantlink.fin.control.api.CentreAdjustmentController;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CentreServiceRegistryTest {
    private final MarketDataBroadcaster broadcaster = mock(MarketDataBroadcaster.class);
    private final CentreServiceRegistry registry = new CentreServiceRegistry(broadcaster);

    private static WebSocketSession session(String id) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        return session;
    }

    @Test
    void aServiceIsOnlineWhileItsHeartbeatsArriveAndOfflineAfterThreeMissed() {
        WebSocketSession session = session("s1");
        registry.hello(session, "centre-pc117", Set.of("pl2612"), 1_000);
        assertEquals(Map.of("online", true, "serviceId", "centre-pc117", "lastSeenAt", "1970-01-01T00:00:01Z"),
            registry.status("pl2612", 1_000));
        assertTrue(registry.heartbeat(session, Set.of("pl2612"), 2_000));
        assertEquals(true, registry.status("pl2612", 5_000).get("online"));
        assertEquals(false, registry.status("pl2612", 5_001).get("online"));
        // the pages hear of the change once, not every second
        registry.check(5_001);
        registry.check(6_000);
        verify(broadcaster, times(2)).broadcast(argThat(event -> event.contains("\"type\":\"centre_service_status\"")));
        verify(broadcaster).broadcast(argThat(event -> event.contains("\"online\":false")));
        // a chain no service ever served is offline with nothing to show
        Map<String, Object> none = registry.status("ag2702", 5_001);
        assertEquals(false, none.get("online"));
        assertNull(none.get("serviceId"));
    }

    @Test
    void aDisconnectedServiceIsOfflineAtOnceAndRemembersWhenItWasLastHeard() {
        WebSocketSession session = session("s1");
        registry.hello(session, "centre-pc117", Set.of("pl2612"), 1_000);
        registry.closed(session, 1_500);
        Map<String, Object> status = registry.status("pl2612", 1_500);
        assertEquals(false, status.get("online"));
        assertEquals("centre-pc117", status.get("serviceId"));
        assertEquals("1970-01-01T00:00:01Z", status.get("lastSeenAt"));
        assertFalse(registry.heartbeat(session, Set.of("pl2612"), 1_600));
        assertFalse(registry.introduced(session));
    }

    @Test
    void aPushReachesOnlyTheServicesServingTheChain() throws Exception {
        WebSocketSession pl = session("s1");
        WebSocketSession ag = session("s2");
        registry.hello(pl, "centre-a", Set.of("pl2612"), 1_000);
        registry.hello(ag, "centre-b", Set.of("ag2702"), 1_000);
        assertEquals(1, registry.push("pl2612", "{\"type\":\"centre_adjustment\"}"));
        verify(pl).sendMessage(new TextMessage("{\"type\":\"centre_adjustment\"}"));
        verify(ag, never()).sendMessage(any());
        // after a roll the heartbeat moves the service to the new chain
        registry.heartbeat(ag, Set.of("ag2704"), 2_000);
        assertEquals(1, registry.push("ag2704", "{}"));
        assertEquals(0, registry.push("ag2702", "{}"));
    }

    @Test
    void aHelloGetsTheLatestOfItsChainsAndAMalformedMessageClosesTheSocket() throws Exception {
        CentreAdjustmentController adjustments = mock(CentreAdjustmentController.class);
        when(adjustments.snapshot(List.of("pl2612"))).thenReturn("{\"type\":\"snapshot\",\"adjustments\":[]}");
        CentreRuntimeWebSocketHandler handler = new CentreRuntimeWebSocketHandler(registry, adjustments);
        WebSocketSession session = session("s1");
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"hello\",\"serviceId\":\"centre-pc117\","
            + "\"chains\":[\"pl2612\"]}"));
        assertTrue(registry.introduced(session));
        verify(session).sendMessage(new TextMessage("{\"type\":\"snapshot\",\"adjustments\":[]}"));
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"heartbeat\",\"chains\":[\"pl2612\"]}"));
        verify(session, never()).close(any(CloseStatus.class));

        WebSocketSession stranger = session("s2");
        handler.handleTextMessage(stranger, new TextMessage("{\"type\":\"heartbeat\",\"chains\":[\"pl2612\"]}"));
        WebSocketSession bad = session("s3");
        handler.handleTextMessage(bad, new TextMessage("{\"type\":\"hello\",\"serviceId\":\"x y\",\"chains\":[]}"));
        WebSocketSession junk = session("s4");
        handler.handleTextMessage(junk, new TextMessage("not json"));
        for (WebSocketSession closed : List.of(stranger, bad, junk)) verify(closed).close(any(CloseStatus.class));
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);
        assertFalse(registry.introduced(session));
    }
}
