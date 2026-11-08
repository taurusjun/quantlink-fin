package com.quantlink.fin.control.telemetry;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class TelemetryBroadcaster {
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    public void register(WebSocketSession session) {
        sessions.add(session);
    }

    public void unregister(WebSocketSession session) {
        sessions.remove(session);
    }

    public void broadcast(String json) {
        sessions.removeIf(session -> !session.isOpen());
        TextMessage message = new TextMessage(json);
        for (WebSocketSession session : sessions) {
            try {
                // WebSocketSession is not safe for concurrent sends. Telemetry
                // and market ticks are published from different threads.
                synchronized (session) {
                    if (session.isOpen()) {
                        session.sendMessage(message);
                    }
                }
            } catch (Exception ex) {
                sessions.remove(session);
            }
        }
    }

    public int sessions() {
        sessions.removeIf(session -> !session.isOpen());
        return sessions.size();
    }
}
