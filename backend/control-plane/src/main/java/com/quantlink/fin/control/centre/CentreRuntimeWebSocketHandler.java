package com.quantlink.fin.control.centre;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.api.CentreAdjustmentController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A centre service's socket. It sends {@code hello} once ({@code serviceId}, {@code chains}) and
 * gets the latest adjustment of each of its chains in reply, so a reconnect never misses one
 * confirmed while it was away; then a {@code heartbeat} every second. Confirmed adjustments are
 * pushed to it by {@link CentreServiceRegistry#push}.
 */
@Component
public class CentreRuntimeWebSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(CentreRuntimeWebSocketHandler.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}");
    private static final Pattern CHAIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,63}");
    private static final int MAX_CHAINS = 200;

    private final CentreServiceRegistry registry;
    private final CentreAdjustmentController adjustments;

    public CentreRuntimeWebSocketHandler(CentreServiceRegistry registry, CentreAdjustmentController adjustments) {
        this.registry = registry;
        this.adjustments = adjustments;
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        JsonNode body;
        try {
            body = JSON.readTree(message.getPayload());
        } catch (IOException ex) {
            refuse(session, "not JSON");
            return;
        }
        String type = body.path("type").asText("");
        long now = System.currentTimeMillis();
        switch (type) {
            case "hello" -> {
                String serviceId = body.path("serviceId").asText("");
                Set<String> chains = chains(body);
                if (!ID.matcher(serviceId).matches() || chains == null) {
                    refuse(session, "bad hello");
                    return;
                }
                registry.hello(session, serviceId, chains, now);
                registry.reply(session, adjustments.snapshot(new ArrayList<>(chains)));
            }
            case "heartbeat" -> {
                Set<String> chains = chains(body);
                if (chains == null) {
                    refuse(session, "bad heartbeat");
                    return;
                }
                if (!registry.heartbeat(session, chains, now)) refuse(session, "heartbeat before hello");
            }
            default -> refuse(session, "unknown message type " + type);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        registry.closed(session, System.currentTimeMillis());
    }

    /** The listed chains, or null when the list is malformed. */
    static Set<String> chains(JsonNode body) {
        JsonNode list = body.path("chains");
        if (!list.isArray() || list.size() > MAX_CHAINS) return null;
        Set<String> out = new LinkedHashSet<>();
        for (JsonNode chain : list) {
            String id = chain.asText("");
            if (!CHAIN.matcher(id).matches()) return null;
            out.add(id);
        }
        return out;
    }

    private static void refuse(WebSocketSession session, String why) throws IOException {
        log.warn("[centre-service] session {} refused: {}", session.getId(), why, QuantLinkLog.event("fin.control.system.centre_runtime_web_socket_handler"));
        session.close(CloseStatus.POLICY_VIOLATION.withReason(why));
    }
}
