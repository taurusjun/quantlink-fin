package com.quantlink.fin.control.config;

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
    public Map<String, Object> issue(Principal principal) {
        String username = principal == null ? "anonymous" : principal.getName();
        return Map.of("ticket", tickets.issue(username), "ttlSeconds", 60);
    }
}
