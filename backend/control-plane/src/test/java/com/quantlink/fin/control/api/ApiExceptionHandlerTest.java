package com.quantlink.fin.control.api;

import com.quantlink.fin.control.config.RequestIdFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiExceptionHandlerTest {
    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void aDatabaseErrorNamesTheRequestIdAndKeepsTheSqlInTheLog() {
        MDC.put(RequestIdFilter.MDC_KEY, "req-7");
        ResponseEntity<Map<String, Object>> answer = new ApiExceptionHandler().handle(
            new DataIntegrityViolationException("INSERT INTO audit_log ..."), new MockHttpServletRequest("PUT", "/x"));
        assertEquals(500, answer.getStatusCode().value());
        String message = String.valueOf(answer.getBody().get("message"));
        assertTrue(message.contains("req-7"), message);
        assertFalse(message.contains("INSERT"), message);
    }
}
