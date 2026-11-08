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
    private final java.util.List<String> expected;

    public AgentTokenVerifier(@Value("${qf.agent.token:}") String tokens) {
        this.expected = tokens == null || tokens.isBlank()
            ? java.util.List.of()
            : java.util.Arrays.stream(tokens.split(","))
                .map(String::trim).filter(value -> !value.isBlank()).toList();
    }

    public void verify(HttpServletRequest request) {
        if (expected.isEmpty()) {
            return;
        }
        String actual = request.getHeader(HEADER);
        if (actual == null || expected.stream().noneMatch(token -> constantTimeEquals(token, actual))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid agent token");
        }
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        byte[] a = expected.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] b = actual.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return java.security.MessageDigest.isEqual(a, b);
    }
}
