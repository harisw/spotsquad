package com.hiddenobject.game.ws;

import com.hiddenobject.game.GameProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final GameSocketHandler handler;
    private final GameProperties properties;

    public WebSocketConfig(GameSocketHandler handler, GameProperties properties) {
        this.handler = handler;
        this.properties = properties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws")
                .addInterceptors(new GameHandshakeInterceptor())
                .setAllowedOrigins(properties.allowedOrigins().toArray(String[]::new));     //Prevent cross-site websocket hijacking
    }
}
