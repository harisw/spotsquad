package com.hiddenobject.game.application;

import com.hiddenobject.game.domain.Room;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class RoomRegistry {
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // no 0/O or 1/I for readability
    private static final int CODE_LENGTH = 6;

    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;

    public RoomRegistry(Clock clock) {
        this.clock = clock;
    }

    public Room create() {
        while(true) {
            Room room = new Room(newCode(), clock);
            if (rooms.putIfAbsent(room.code(), room) == null) return room;
        }
    }

    public Optional<Room> find(String code) {
        return Optional.ofNullable(rooms.get(code));
    }

    @Scheduled(fixedDelay = 60_000)
    void removeAbandonedRooms() {
        rooms.values().removeIf(Room::closeIfAbandoned);
    }

    private String newCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
}
