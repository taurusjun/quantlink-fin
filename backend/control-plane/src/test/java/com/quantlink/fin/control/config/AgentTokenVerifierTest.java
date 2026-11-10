package com.quantlink.fin.control.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentTokenVerifierTest {
    @Test
    void tokenCannotBeReusedForAnotherAgent() {
        AgentTokenVerifier verifier = new AgentTokenVerifier(
            "agent-a:token-a,agent-b:token-b,legacy-global", "SHADOW");
        assertDoesNotThrow(() -> verifier.verify(request("token-a"), "agent-a"));
        assertThrows(ResponseStatusException.class,
            () -> verifier.verify(request("token-a"), "agent-b"));
        assertThrows(ResponseStatusException.class,
            () -> verifier.verify(request("legacy-global"), "agent-a"));
        assertDoesNotThrow(() -> verifier.verify(request("legacy-global")));
    }

    private static MockHttpServletRequest request(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(AgentTokenVerifier.HEADER, token);
        return request;
    }
}
