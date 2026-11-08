package com.quantlink.fin.control.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/ws-ticket")
public class WsTicketController {
    private final WsTicketService tickets;

    public WsTicketController(WsTicketService tickets) {
        this.tickets = tickets;
    }

    @GetMapping
    public Map<String, Object> issue(Principal principal,
                                     HttpServletRequest request,
                                     HttpServletResponse response) {
        String username = principal == null ? "anonymous" : principal.getName();
        String ticket = tickets.issue(username);
        // The browser WebSocket API cannot set an Authorization header. Put
        // the one-time ticket in an HttpOnly same-site cookie so it never
        // appears in access logs or Referer headers.
        ResponseCookie cookie = ResponseCookie.from("QF_WS_TICKET", ticket)
            .httpOnly(true)
            .secure(request.isSecure())
            .sameSite("Strict")
            .path("/ws")
            .maxAge(java.time.Duration.ofSeconds(60))
            .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        return Map.of("ticket", ticket, "ttlSeconds", 60);
    }
}
