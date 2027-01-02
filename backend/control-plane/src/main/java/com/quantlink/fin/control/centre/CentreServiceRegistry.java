package com.quantlink.fin.control.centre;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The centre services connected to the control plane (docs/architecture/33 §5.2): which chains
 * each serves, when it was last heard from, and the push of a newly confirmed adjustment to the
 * services that serve its chain.
 *
 * <p>A service sends a heartbeat every second; one not heard from for {@link #OFFLINE_AFTER_MS}
 * is offline for its chains, which the chain page shows and the log records. This is liveness of
 * a connection, not derived data: nothing here depends on market data.</p>
 */
@Component
public class CentreServiceRegistry {
    static final String STATUS_EVENT = "centre_service_status";
    /** Three missed heartbeats. */
    static final long OFFLINE_AFTER_MS = 3_000;
    private static final Logger log = LoggerFactory.getLogger(CentreServiceRegistry.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int SEND_BUFFER_BYTES = 4 * 1024 * 1024;

    /** One connected service. */
    private static final class Link {
        final WebSocketSession session;
        final String serviceId;
        volatile Set<String> chains;
        volatile long lastSeenMs;

        Link(WebSocketSession session, String serviceId, Set<String> chains, long nowMs) {
            this.session = session;
            this.serviceId = serviceId;
            this.chains = chains;
            this.lastSeenMs = nowMs;
        }
    }

    /** The last service heard for a chain, kept after it disconnects so the page can say since when. */
    private record Seen(String serviceId, long lastSeenMs) {
    }

    private final MarketDataBroadcaster broadcaster;
    private final Map<String, Link> links = new ConcurrentHashMap<>();
    private final Map<String, Seen> seen = new ConcurrentHashMap<>();
    /** The online state last announced per chain; changes are pushed to the pages. */
    private final Map<String, Boolean> announced = new HashMap<>();

    public CentreServiceRegistry(MarketDataBroadcaster broadcaster) {
        this.broadcaster = broadcaster;
    }

    /** A service introduced itself on {@code session}; sends go through a thread-safe decorator. */
    public void hello(WebSocketSession session, String serviceId, Set<String> chains, long nowMs) {
        WebSocketSession safe = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, SEND_BUFFER_BYTES);
        links.put(session.getId(), new Link(safe, serviceId, Set.copyOf(chains), nowMs));
        for (String chainId : chains) seen.put(chainId, new Seen(serviceId, nowMs));
        log.info("[centre-service] {} connected for {} chains", serviceId, chains.size(), QuantLinkLog.event("fin.control.system.centre_service_registry"));
        check(nowMs);
    }

    /** A heartbeat; the chains may have changed after a roll. @return false for an unknown session */
    public boolean heartbeat(WebSocketSession session, Set<String> chains, long nowMs) {
        Link link = links.get(session.getId());
        if (link == null) return false;
        link.chains = Set.copyOf(chains);
        link.lastSeenMs = nowMs;
        for (String chainId : chains) seen.put(chainId, new Seen(link.serviceId, nowMs));
        return true;
    }

    public void closed(WebSocketSession session, long nowMs) {
        Link link = links.remove(session.getId());
        if (link != null) {
            log.warn("[centre-service] {} disconnected", link.serviceId, QuantLinkLog.event("fin.control.system.centre_service_registry"));
            check(nowMs);
        }
    }

    /** The session sent its hello. */
    public boolean introduced(WebSocketSession session) {
        return links.containsKey(session.getId());
    }

    /** Sends {@code json} to every service serving {@code chainId}. @return services reached */
    public int push(String chainId, String json) {
        int sent = 0;
        for (Link link : links.values()) {
            if (!link.chains.contains(chainId)) continue;
            if (send(link.session, json)) sent++;
        }
        return sent;
    }

    /** Sends {@code json} on {@code session}'s decorated sender. */
    public boolean reply(WebSocketSession session, String json) {
        Link link = links.get(session.getId());
        return link != null && send(link.session, json);
    }

    /**
     * Whether a service serving {@code chainId} was heard from within the limit: {@code online},
     * {@code serviceId}, {@code lastSeenAt} (null when no service ever served the chain).
     */
    public Map<String, Object> status(String chainId, long nowMs) {
        Link best = null;
        for (Link link : links.values()) {
            if (link.chains.contains(chainId) && (best == null || link.lastSeenMs > best.lastSeenMs)) best = link;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (best != null) {
            out.put("online", nowMs - best.lastSeenMs <= OFFLINE_AFTER_MS);
            out.put("serviceId", best.serviceId);
            out.put("lastSeenAt", Instant.ofEpochMilli(best.lastSeenMs).toString());
            return out;
        }
        Seen last = seen.get(chainId);
        out.put("online", false);
        out.put("serviceId", last == null ? null : last.serviceId());
        out.put("lastSeenAt", last == null ? null : Instant.ofEpochMilli(last.lastSeenMs()).toString());
        return out;
    }

    @Scheduled(fixedDelay = 1_000)
    public void checkNow() {
        check(System.currentTimeMillis());
    }

    /** Announces every chain whose service went online or offline since the last check. */
    synchronized void check(long nowMs) {
        for (String chainId : List.copyOf(seen.keySet())) {
            Map<String, Object> status = status(chainId, nowMs);
            boolean online = Boolean.TRUE.equals(status.get("online"));
            Boolean before = announced.put(chainId, online);
            if (before != null && before == online) continue;
            if (!online && before != null) {
                log.error("[centre-service] {} offline for chain {} since {}: confirmed adjustments wait for it",
                    status.get("serviceId"), chainId, status.get("lastSeenAt"), QuantLinkLog.event("fin.control.system.centre_service_registry"));
            } else if (online && Boolean.FALSE.equals(before)) {
                log.info("[centre-service] {} online again for chain {}", status.get("serviceId"), chainId, QuantLinkLog.event("fin.control.system.centre_service_registry"));
            }
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("type", STATUS_EVENT);
            event.put("chainId", chainId);
            event.put("service", status);
            try {
                broadcaster.broadcast(JSON.writeValueAsString(event));
            } catch (JsonProcessingException ex) {
                log.error("[centre-service] status of {} not serialisable", chainId, QuantLinkLog.event("fin.control.system.centre_service_registry"), ex);
            }
        }
    }

    private static boolean send(WebSocketSession session, String json) {
        try {
            session.sendMessage(new TextMessage(json));
            return true;
        } catch (IOException | RuntimeException ex) {
            log.warn("[centre-service] send failed: {}", ex.getMessage(), QuantLinkLog.event("fin.control.system.centre_service_registry"));
            return false;
        }
    }
}
