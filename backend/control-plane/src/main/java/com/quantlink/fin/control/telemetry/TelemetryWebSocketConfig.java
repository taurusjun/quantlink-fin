package com.quantlink.fin.control.telemetry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class TelemetryWebSocketConfig implements WebSocketConfigurer {
    private final TelemetryWebSocketHandler handler;
    private final String[] allowedOrigins;

    public TelemetryWebSocketConfig(TelemetryWebSocketHandler handler,
                                    @Value("${qf.ws.allowed-origins:https://101.43.54.190:8443,https://localhost:*,http://localhost:*,https://127.0.0.1:*,http://127.0.0.1:*}") String allowedOrigins) {
        this.handler = handler;
        this.allowedOrigins = allowedOrigins.split(",");
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/telemetry")
            .setAllowedOriginPatterns(allowedOrigins);
    }
}
