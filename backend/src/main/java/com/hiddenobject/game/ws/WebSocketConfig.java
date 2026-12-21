package com.hiddenobject.game.ws;

import com.hiddenobject.game.GameProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.nio.charset.StandardCharsets;

@Configuration
@EnableWebSocket
class WebSocketConfig implements WebSocketConfigurer {
    private final GameSocketHandler handler;
    private final GameProperties properties;

    WebSocketConfig(GameSocketHandler handler, GameProperties properties) {
        this.handler = handler;
        this.properties = properties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws")
                .addInterceptors(new GameHandshakeInterceptor())
                .setAllowedOrigins(properties.allowedOrigins().toArray(String[]::new));     //Prevent cross-site websocket hijacking
    }

    /** Every replica listens to the one channel that carries the rooms' broadcasts (ADR-16). */
    @Bean
    @ConditionalOnWebApplication // the level import has no sockets, and needs no channel
    RedisMessageListenerContainer roomEvents(RedisConnectionFactory redis, RoomConnections connections) {
        var container = new RedisMessageListenerContainer();
        container.setConnectionFactory(redis);
        container.addMessageListener((message, pattern) ->
                connections.deliver(new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(RoomConnections.CHANNEL));
        return container;
    }
}
