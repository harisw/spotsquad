package com.hiddenobject.game.application;

import com.hiddenobject.game.domain.Room;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Where rooms live between commands (ADR-16). Every replica of the backend reads and writes the same rooms.
 * A room nobody is connected to expires after {@link Room#EMPTY_ROOM_TTL}, so there is nothing to sweep.
 */
public interface RoomStore {

    /** A new empty room. Returns its code. */
    String create();

    /** Runs a query on the room as it is now, and saves nothing. Empty if there is no such room. */
    <T> Optional<T> read(String code, Function<Room, T> query);

    /**
     * The room's consistency boundary: loads it, runs the command, and saves it only if nobody saved it meanwhile.
     * Otherwise it runs the command again on the newer room, so the command may run more than once: it must be a
     * call on the room and nothing else, with no I/O. Empty if there is no such room.
     */
    <T> Optional<T> update(String code, Function<Room, T> command);

    /** Codes of the rooms whose round deadline is at or before {@code now}. */
    List<String> findCodesPastDeadline(Instant now);
}
