package com.hiddenobject.game.application;

import com.hiddenobject.game.domain.Room;
import com.hiddenobject.game.domain.RoomSnapshot;
import com.hiddenobject.game.domain.RoomState;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** Test fake: rooms in a map, for use-case tests that need no Redis. The real store is RedisRoomStore. */
final class InMemoryRoomStore implements RoomStore {
    final Map<String, Room> rooms = new LinkedHashMap<>();
    private final Clock clock;

    InMemoryRoomStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public String create(boolean solo) {
        String code = "ROOM" + (rooms.size() + 1);
        rooms.put(code, new Room(code, solo, clock));
        return code;
    }

    @Override
    public <T> Optional<T> read(String code, Function<Room, T> query) {
        return Optional.ofNullable(rooms.get(code)).map(query);
    }

    @Override
    public <T> Optional<T> update(String code, Function<Room, T> command) {
        return Optional.ofNullable(rooms.get(code)).map(command);
    }

    @Override
    public List<String> findCodesPastDeadline(Instant now) {
        return rooms.values().stream()
                .map(Room::snapshot)
                .filter(r -> r.state() == RoomState.PLAYING && r.deadline() != null && !r.deadline().isAfter(now))
                .map(RoomSnapshot::code)
                .toList();
    }
}
