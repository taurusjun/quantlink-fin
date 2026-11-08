package com.quantlink.fin.control.config;

import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Short-lived, single-use WebSocket tickets. Never put Basic credentials in WS URLs. */
@Service
public class WsTicketService {
    public record Ticket(String username, Instant expiresAt) {
    }

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();
    private final long ttlSeconds = 60;

    public String issue(String username) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tickets.put(token, new Ticket(username, Instant.now().plusSeconds(ttlSeconds)));
        return token;
    }

    public String consume(String token) {
        if (token == null || token.isBlank()) return null;
        Ticket ticket = tickets.remove(token);
        if (ticket == null) return null;
        if (Instant.now().isAfter(ticket.expiresAt())) return null;
        tickets.entrySet().removeIf(entry -> Instant.now().isAfter(entry.getValue().expiresAt()));
        return ticket.username();
    }
}
