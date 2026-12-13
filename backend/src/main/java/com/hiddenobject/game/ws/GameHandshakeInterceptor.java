package com.hiddenobject.game.ws;

import com.hiddenobject.session.SessionKeys;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.support.HttpSessionHandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Locale;
import java.util.Map;

public class GameHandshakeInterceptor extends HttpSessionHandshakeInterceptor {
    static final String ROOM_CODE = "roomCode";

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Map<String, Object> attributes) throws Exception {
        boolean ok = super.beforeHandshake(request, response, handler, attributes);

        String room = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("room");

        if (!ok || room == null || !attributes.containsKey(SessionKeys.PLAYER_ID)) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }

        attributes.put(ROOM_CODE, room.toUpperCase(Locale.ROOT));
        return true;
    }
}
