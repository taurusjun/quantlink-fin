package com.quantlink.fin.control.market;

import jakarta.websocket.SendHandler;
import jakarta.websocket.SendResult;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class MarketDataBroadcaster {
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    public void register(WebSocketSession session) {
        sessions.put(session.getId(), session);
    }

    public void unregister(WebSocketSession session) {
        sessions.remove(session.getId());
    }

    public void broadcast(String json) {
        sessions.entrySet().removeIf(entry -> !entry.getValue().isOpen());
        for (WebSocketSession session : sessions.values()) {
            try {
                if (!session.isOpen()) continue;
                synchronized (session) {
                    if (session instanceof NativeWebSocketSession nativeSession) {
                        // Tomcat's native async remote queues the write and returns
                        // immediately. A slow browser must not stall tick ingestion.
                        ((jakarta.websocket.Session) nativeSession.getNativeSession())
                            .getAsyncRemote().sendText(json,
                            new SendHandler() {
                                @Override
                                public void onResult(SendResult result) {
                                    // A single async write failure (usually browser
                                    // backpressure) must not evict the session. The
                                    // next event will retry; only a closed session is
                                    // removed.
                                    if (!session.isOpen()) sessions.remove(session.getId());
                                }
                            });
                    } else {
                        session.sendMessage(new org.springframework.web.socket.TextMessage(json));
                    }
                }
            } catch (Exception ex) {
                // TEXT_FULL_WRITING / transient container backpressure is not
                // a closed session. Keep it and let a later event retry.
                if (!session.isOpen()) sessions.remove(session.getId());
            }
        }
    }

    public int sessions() {
        sessions.entrySet().removeIf(entry -> !entry.getValue().isOpen());
        return sessions.size();
    }
}
