package com.quantlink.fin.control.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Basic-auth failure lockout. This is intentionally in-memory and per-node:
 * the current deployment is single-node; a shared limiter belongs at the
 * ingress/Redis layer when HA is enabled.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LoginFailureFilter extends OncePerRequestFilter {
    private static final int MAX_FAILURES = 10;
    private static final long WINDOW_MILLIS = 15 * 60 * 1000L;
    private static final long LOCK_MILLIS = 15 * 60 * 1000L;

    private static final class State {
        int failures;
        long firstFailureMs;
        long lockedUntilMs;
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String username = basicUsername(request);
        if (username == null) {
            chain.doFilter(request, response);
            return;
        }
        String key = request.getRemoteAddr() + "|" + username;
        State state = states.computeIfAbsent(key, ignored -> new State());
        long now = System.currentTimeMillis();
        synchronized (state) {
            if (state.lockedUntilMs > now) {
                response.setStatus(429);
                response.setContentType("application/json");
                response.getWriter().write("{\"error\":\"too many authentication failures\"}");
                return;
            }
            if (state.lockedUntilMs > 0 && state.lockedUntilMs <= now) {
                state.lockedUntilMs = 0;
                state.failures = 0;
                state.firstFailureMs = 0;
            }
        }
        chain.doFilter(request, response);
        if (response.getStatus() == 401) {
            synchronized (state) {
                long current = System.currentTimeMillis();
                if (state.firstFailureMs == 0 || current - state.firstFailureMs > WINDOW_MILLIS) {
                    state.firstFailureMs = current;
                    state.failures = 0;
                }
                state.failures++;
                if (state.failures >= MAX_FAILURES) {
                    state.lockedUntilMs = current + LOCK_MILLIS;
                }
            }
        } else if (response.getStatus() < 400) {
            synchronized (state) {
                state.failures = 0;
                state.firstFailureMs = 0;
                state.lockedUntilMs = 0;
            }
        }
    }

    private static String basicUsername(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Basic ")) return null;
        try {
            String decoded = new String(Base64.getDecoder().decode(header.substring(6).trim()),
                StandardCharsets.UTF_8);
            int colon = decoded.indexOf(':');
            return colon <= 0 ? null : decoded.substring(0, colon);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
