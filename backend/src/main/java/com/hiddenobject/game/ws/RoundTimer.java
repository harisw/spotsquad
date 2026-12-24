package com.hiddenobject.game.ws;

import com.hiddenobject.game.application.EndedRound;
import com.hiddenobject.game.application.GameService;
import com.hiddenobject.game.ws.protocol.ProtocolMapper;
import com.hiddenobject.game.ws.protocol.ServerMessage;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** One sweep over all rooms instead of a timer per round, so there is nothing to cancel when a round ends early. */
@Component
class RoundTimer {
    private final GameService game;
    private final RoomConnections connections;

    RoundTimer(GameService game, RoomConnections connections) {
        this.game = game;
        this.connections = connections;
    }

    @Scheduled(fixedDelay = 500)
    void endExpiredRounds() {
        for (EndedRound ended : game.endExpiredRounds()) {
            connections.broadcast(ended.roomCode(), new ServerMessage.RoundOver(ProtocolMapper.toResult(ended.result())));
        }
    }
}
