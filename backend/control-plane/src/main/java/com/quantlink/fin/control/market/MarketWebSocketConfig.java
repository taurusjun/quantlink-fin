package com.quantlink.fin.control.market;

import com.quantlink.fin.control.config.WsAuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class MarketWebSocketConfig implements WebSocketConfigurer {
    private final MarketWebSocketHandler handler;
    private final String[] allowedOrigins;
    private final WsAuthInterceptor authInterceptor;

    public MarketWebSocketConfig(MarketWebSocketHandler handler,
                                  WsAuthInterceptor authInterceptor,
                                  @Value("${qf.ws.allowed-origins:https://101.43.54.190:8443,https://fin.megaresearch.cn:8443,https://api.megaresearch.cn:8443,https://*.megaresearch.cn:*,https://localhost:*,http://localhost:*,https://127.0.0.1:*,http://127.0.0.1:*}") String allowedOrigins) {
        this.handler = handler;
        this.authInterceptor = authInterceptor;
        this.allowedOrigins = allowedOrigins.split(",");
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/market")
            .addInterceptors(authInterceptor)
            .setAllowedOriginPatterns(allowedOrigins);
    }
}
