package com.quantlink.fin.control.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StressControllerTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final StressBroker broker = new StressBroker();
    private final StressController controller = new StressController(broker);
    private final MockMvc http = MockMvcBuilders.standaloneSetup(controller).build();

    private static StressController.StressRequest request(Double forwardPct, Double atm) {
        return new StressController.StressRequest("ag2702", forwardPct, atm, -1.0, 0.5, null);
    }

    @Test
    void theStrategyGetsTheRequestAndThePageGetsItsAnswerUnchanged() throws Exception {
        assertNull(broker.next("S1", 1));
        CompletableFuture<StressBroker.Request> strategy = CompletableFuture.supplyAsync(() -> {
            try {
                // over HTTP, as the strategy process does it: the body goes through Spring's own JSON
                String body = http.perform(get("/api/v1/strategy-runtime/stress/next").param("strategyId", "S1"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
                StressBroker.Request next = JSON.readValue(body, StressBroker.Request.class);
                http.perform(post("/api/v1/strategy-runtime/stress/result").contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("requestId", next.requestId(), "pnlChange", -1234.5,
                            "rows", List.of(Map.of("instrumentId", "ag2702", "position", -1))))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.delivered").value(true));
                return next;
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
        http.perform(post("/api/v1/strategies/S1/stress").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(request(-3.0, 4.0))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.pnlChange").value(-1234.5))
            .andExpect(jsonPath("$.rows[0].position").value(-1));
        StressBroker.Request seen = strategy.get(5, TimeUnit.SECONDS);
        assertEquals("ag2702", seen.chainId());
        assertEquals(-3.0, seen.forwardPct());
        assertEquals(4.0, seen.atm());
        assertEquals(-1.0, seen.skew());
        assertEquals(0.5, seen.curvature());
        assertFalse(seen.stickyStrike());
        // answered already: a second result has nobody to go to
        assertEquals(Map.of("delivered", false), controller.result(Map.of("requestId", seen.requestId())));
    }

    @Test
    void anAbsentStrategyIsSaidAtOnceAndASilentOneTimesOut() throws Exception {
        ResponseStatusException offline = assertThrows(ResponseStatusException.class,
            () -> controller.stress("S1", request(0.0, 1.0)));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, offline.getStatusCode());

        broker.next("S1", 1);
        long now = System.currentTimeMillis();
        assertTrue(broker.online("S1", now));
        assertFalse(broker.online("S1", now + StressBroker.LIVE_MS + 1_000));
        assertNull(broker.ask("S1", new StressBroker.Request("r1", "ag2702", 0, 0, 0, 0, false), 20));
        // the request nobody waits for is not handed out later
        assertNull(broker.next("S1", 1));
    }

    @Test
    void parametersOutOfRangeNeverReachTheStrategy() {
        for (Double bad : new Double[] {51.0, -51.0, Double.NaN}) {
            ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> controller.stress("S1", request(bad, 0.0)));
            assertEquals(HttpStatus.BAD_REQUEST, refused.getStatusCode());
        }
    }
}
