package com.hiddenobject.game.application;

import com.hiddenobject.game.GameProperties;
import com.hiddenobject.game.domain.ClickOutcome;
import com.hiddenobject.game.domain.DisconnectResult;
import com.hiddenobject.game.domain.JoinResult;
import com.hiddenobject.game.domain.Level;
import com.hiddenobject.game.domain.Player;
import com.hiddenobject.game.domain.Point;
import com.hiddenobject.game.domain.Room;
import com.hiddenobject.game.domain.StartResult;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * The game's use cases. Each one returns a domain result; turning it into a message
 * and deciding who receives it is the adapter's job.
 */
@Service
public class GameService {
    private final RoomRegistry rooms;
    private final LevelCatalog levels;
    private final GameProperties properties;

    public GameService(RoomRegistry rooms, LevelCatalog levels, GameProperties properties) {
        this.rooms = rooms;
        this.levels = levels;
        this.properties = properties;
    }

    public Optional<Room> findRoom(String code) {
        return rooms.find(code);
    }

    public Room createRoom() {
        return rooms.create();
    }

    public JoinResult join(Room room, Player player) {
        return room.join(player);
    }

    public StartResult start(Room room, String playerId) {
        if (!room.isHost(playerId)) return new StartResult.NotHost(); // cheap check first: non-hosts cause no database work
        Level level = levels.randomLevel(properties.defaultLocale()); // I/O, outside the room's lock
        return room.start(playerId, level);                          // re-checked under the lock: the host may have left meanwhile
    }

    public ClickOutcome click(Room room, String playerId, Point point) {
        return room.click(playerId, point);
    }

    public DisconnectResult leave(Room room, String playerId) {
        return room.disconnect(playerId);
    }
}
