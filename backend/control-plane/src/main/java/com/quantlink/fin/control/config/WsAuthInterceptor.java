package com.quantlink.fin.control.config;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

@Component
public class WsAuthInterceptor implements HandshakeInterceptor {
    private final WsTicketService tickets;

    public WsAuthInterceptor(WsTicketService tickets) {
        this.tickets = tickets;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String ticket = cookieTicket(request);
        if (ticket == null) {
            // Backward-compatible query fallback for older clients.
            ticket = UriComponentsBuilder.fromUri(request.getURI()).build()
                .getQueryParams().getFirst("ticket");
        }
        String username = tickets.consume(ticket);
        if (username == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put("username", username);
        return true;
    }

    private static String cookieTicket(ServerHttpRequest request) {
        String header = request.getHeaders().getFirst(HttpHeaders.COOKIE);
        if (header == null) return null;
        for (String part : header.split(";")) {
            String value = part.trim();
            if (value.startsWith("QF_WS_TICKET=")) {
                return value.substring("QF_WS_TICKET=".length());
            }
        }
        return null;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
    }
}
