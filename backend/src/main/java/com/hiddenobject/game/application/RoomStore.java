package com.hiddenobject.game.application;

import com.hiddenobject.game.domain.Room;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** Every replica reads and writes the same rooms. An empty one expires after {@link Room#EMPTY_ROOM_TTL} (ADR-16). */
public interface RoomStore {

    /** Returns the new room's code. */
    String create(boolean solo);

    /** Saves nothing. Empty if there is no such room. */
    <T> Optional<T> read(String code, Function<Room, T> query);

    /**
     * The command may run more than once, because another replica can save the room first. So it must only call the
     * room, and do no I/O. Empty if there is no such room.
     */
    <T> Optional<T> update(String code, Function<Room, T> command);

    List<String> findCodesPastDeadline(Instant now);
}
