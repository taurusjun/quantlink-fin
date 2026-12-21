package com.quantlink.fin.control.centre;

import com.quantlink.fin.control.config.WsAuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * The centre services' connection (docs/architecture/33 §5.2): a confirmed adjustment is pushed
 * here, the services' heartbeats arrive here. Same one-time ticket as the browser sockets; a
 * service is not a browser and sends no Origin, so no origin list applies.
 */
@Configuration
@EnableWebSocket
public class CentreRuntimeWebSocketConfig implements WebSocketConfigurer {
    private final CentreRuntimeWebSocketHandler handler;
    private final WsAuthInterceptor authInterceptor;

    public CentreRuntimeWebSocketConfig(CentreRuntimeWebSocketHandler handler, WsAuthInterceptor authInterceptor) {
        this.handler = handler;
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/centre-runtime").addInterceptors(authInterceptor);
    }
}
