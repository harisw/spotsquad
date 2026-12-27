package com.hiddenobject.game.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Everything a {@link Room} holds, so a store can save it and bring it back. Plain data: the rules stay in Room.
 * {@code players} is in join order, which decides who is host. {@code level}, {@code mode} and {@code startedAt}
 * are null before the first round, {@code deadline} when the round has no clock, and {@code result} until the
 * round is over. {@code hinted} is null in a room saved before there were hints.
 */
public record RoomSnapshot(String code, boolean solo, List<Player> players, Map<String, Integer> connections,
                           Map<String, String> foundBy, List<String> hinted, Map<String, Instant> cooldownUntil,
                           RoomState state, Level level, GameMode mode, Instant startedAt, Instant deadline, RoundResult result) {

    public RoomSnapshot {
        players = List.copyOf(players);
        connections = Map.copyOf(connections);
        foundBy = Map.copyOf(foundBy);
        hinted = hinted == null ? List.of() : List.copyOf(hinted);
        cooldownUntil = Map.copyOf(cooldownUntil);
    }

    /** Somebody has a socket open in this room. */
    public boolean hasConnectedPlayers() {
        return !connections.isEmpty();
    }
}
