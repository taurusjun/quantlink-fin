package com.quantlink.fin.control.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Optional second factor for agent-only control-plane endpoints. Basic auth
 * remains the transport credential; this token binds a request to the local
 * agent configuration and is disabled when qf.agent.token is blank.
 */
@Component
public class AgentTokenVerifier {
    public static final String HEADER = "X-Agent-Token";
    private final java.util.List<String> global;
    private final java.util.Map<String, java.util.List<String>> bound;

    public AgentTokenVerifier(@Value("${qf.agent.token:}") String tokens,
                              @Value("${qf.environment:SHADOW}") String environment) {
        java.util.List<String> globals = new java.util.ArrayList<>();
        java.util.Map<String, java.util.List<String>> perAgent = new java.util.HashMap<>();
        if (tokens != null && !tokens.isBlank()) {
            for (String raw : tokens.split(",")) {
                String value = raw.trim();
                if (value.isBlank()) continue;
                int colon = value.indexOf(':');
                if (colon > 0) {
                    String agentId = value.substring(0, colon).trim();
                    String token = value.substring(colon + 1).trim();
                    if (!agentId.isBlank() && !token.isBlank()) {
                        perAgent.computeIfAbsent(agentId,
                            ignored -> new java.util.ArrayList<>()).add(token);
                    }
                } else {
                    globals.add(value);
                }
            }
        }
        this.global = java.util.List.copyOf(globals);
        this.bound = java.util.Map.copyOf(perAgent);
        // P2-04: in LIVE the agent token is a required second factor. Refuse to
        // start instead of silently accepting unauthenticated agent calls.
        if ("LIVE".equalsIgnoreCase(environment) && global.isEmpty() && bound.isEmpty()) {
            throw new IllegalStateException(
                "qf.agent.token must be configured when qf.environment=LIVE");
        }
    }

    public void verify(HttpServletRequest request) {
        verify(request, null);
    }

    /** A token configured as agentId:token is accepted only for that agent. */
    public void verify(HttpServletRequest request, String agentId) {
        if (global.isEmpty() && bound.isEmpty()) {
            return;
        }
        String actual = request.getHeader(HEADER);
        if (actual == null || actual.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid agent token");
        }
        java.util.List<String> allowed = agentId == null || agentId.isBlank()
            ? global : bound.getOrDefault(agentId, global);
        if (allowed.stream().noneMatch(token -> constantTimeEquals(token, actual))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid agent token");
        }
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        byte[] a = expected.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] b = actual.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return java.security.MessageDigest.isEqual(a, b);
    }
}
