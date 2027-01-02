package com.quantlink.fin.runner.centre;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.http.WebSocket;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The centre service's socket to the control plane (docs/architecture/33 §5.2).
 *
 * <p>On every (re)connect it says {@code hello} with its chains and gets the latest adjustment
 * of each in reply, so a version confirmed while it was away is never missed; afterwards each
 * confirmed version is pushed as it happens. A {@code heartbeat} every second tells the control
 * plane, and through it the chain page, that the service is alive. A lost connection is dialled
 * again after 1, 2, then every 5 seconds; trading never waits for it.</p>
 *
 * <p>{@link #tick} runs on the adjustment thread; the listener callbacks on the HTTP client's.</p>
 */
public final class CentreAdjustLink implements WebSocket.Listener {
    private static final Logger log = LoggerFactory.getLogger(CentreAdjustLink.class);

    /** Opens the socket: fetches a ticket and dials; completes exceptionally when it cannot. */
    public interface Dialer {
        CompletableFuture<WebSocket> dial(WebSocket.Listener listener);
    }

    static final long HEARTBEAT_MS = 1_000;
    private static final long[] REDIAL_MS = {1_000, 2_000, 5_000};
    private static final ObjectMapper JSON = new ObjectMapper();

    private final String serviceId;
    private final Supplier<List<String>> chains;
    private final Dialer dialer;
    private final Consumer<JsonNode> onAdjustment;
    private final StringBuilder partial = new StringBuilder();
    private WebSocket socket;
    private CompletableFuture<WebSocket> dialing;
    /** Sends are chained: the socket takes one outstanding text at a time. */
    private CompletableFuture<?> sending = CompletableFuture.completedFuture(null);
    private int failures;
    private long nextDialMs;
    private long nextBeatMs;
    private boolean downWarned;

    public CentreAdjustLink(String serviceId, Supplier<List<String>> chains, Dialer dialer,
                            Consumer<JsonNode> onAdjustment) {
        this.serviceId = serviceId;
        this.chains = chains;
        this.dialer = dialer;
        this.onAdjustment = onAdjustment;
    }

    /** Dials when down and due; sends the heartbeat when up and due. */
    public synchronized void tick(long nowMs) {
        if (socket != null) {
            if (nowMs >= nextBeatMs) {
                nextBeatMs = nowMs + HEARTBEAT_MS;
                send(message("heartbeat"));
            }
            return;
        }
        if (dialing != null || nowMs < nextDialMs) return;
        CompletableFuture<WebSocket> attempt;
        try {
            attempt = dialer.dial(this);
        } catch (RuntimeException ex) {
            attempt = CompletableFuture.failedFuture(ex);
        }
        dialing = attempt;
        attempt.whenComplete((ws, error) -> {
            if (error != null) failed(null, System.currentTimeMillis(), "not connected: " + rootMessage(error));
        });
    }

    public synchronized boolean connected() {
        return socket != null;
    }

    @Override
    public void onOpen(WebSocket webSocket) {
        synchronized (this) {
            socket = webSocket;
            dialing = null;
            failures = 0;
            partial.setLength(0);
            sending = CompletableFuture.completedFuture(null);
            nextBeatMs = System.currentTimeMillis() + HEARTBEAT_MS;
            if (downWarned) log.info("[centre] control plane link up again", QuantLinkLog.event("fin.runner.system.centre_adjust_link"));
            downWarned = false;
            send(message("hello"));
        }
        webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        String whole = null;
        synchronized (this) {
            partial.append(data);
            if (last) {
                whole = partial.toString();
                partial.setLength(0);
            }
        }
        if (whole != null) handle(whole);
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        failed(webSocket, System.currentTimeMillis(), "closed by the control plane (" + statusCode + " " + reason + ")");
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        failed(webSocket, System.currentTimeMillis(), "failed: " + rootMessage(error));
    }

    /** One whole message from the control plane: a snapshot after hello, or one pushed version. */
    void handle(String text) {
        JsonNode body;
        try {
            body = JSON.readTree(text);
        } catch (JsonProcessingException ex) {
            log.warn("[centre] control plane message unreadable: {}", ex.getOriginalMessage(), QuantLinkLog.event("fin.runner.system.centre_adjust_link"));
            return;
        }
        switch (body.path("type").asText("")) {
            case "snapshot" -> {
                for (JsonNode adjustment : body.path("adjustments")) onAdjustment.accept(adjustment);
            }
            case "centre_adjustment" -> onAdjustment.accept(body.path("adjustment"));
            default -> {
                // nothing else is sent to a centre service
            }
        }
    }

    /** {@code from}: the socket that failed; a late report of an old one is ignored. */
    private synchronized void failed(WebSocket from, long nowMs, String why) {
        if (from != null && from != socket) return;
        socket = null;
        dialing = null;
        long wait = REDIAL_MS[Math.min(failures, REDIAL_MS.length - 1)];
        failures++;
        nextDialMs = nowMs + wait;
        if (!downWarned) {
            log.info("[centre] control plane link {}; adjustments in force stay, dialling again every few seconds", why, QuantLinkLog.event("fin.runner.system.centre_adjust_link"));
            downWarned = true;
        }
    }

    private void send(String text) {
        WebSocket target = socket;
        if (target == null) return;
        sending = sending.handle((ignored, error) -> null)
            .thenCompose(ignored -> target.sendText(text, true))
            .whenComplete((ignored, error) -> {
                if (error != null) failed(target, System.currentTimeMillis(), "send failed: " + rootMessage(error));
            });
    }

    private String message(String type) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type);
        out.put("serviceId", serviceId);
        out.put("chains", chains.get());
        try {
            return JSON.writeValueAsString(out);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("link message not serialisable", ex);
        }
    }

    private static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getClass().getSimpleName() + (root.getMessage() == null ? "" : ": " + root.getMessage());
    }
}
