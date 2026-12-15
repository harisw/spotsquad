package com.hiddenobject.game.application;

import com.hiddenobject.game.GameProperties;
import com.hiddenobject.game.domain.ClickOutcome;
import com.hiddenobject.game.domain.DailyWeek;
import com.hiddenobject.game.domain.DisconnectResult;
import com.hiddenobject.game.domain.GameMode;
import com.hiddenobject.game.domain.GiveUpResult;
import com.hiddenobject.game.domain.JoinResult;
import com.hiddenobject.game.domain.Level;
import com.hiddenobject.game.domain.LevelChoice;
import com.hiddenobject.game.domain.Player;
import com.hiddenobject.game.domain.Point;
import com.hiddenobject.game.domain.Room;
import com.hiddenobject.game.domain.StartResult;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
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
    private final Clock clock;
    private final ObservationRegistry observations;

    GameService(RoomRegistry rooms, LevelCatalog levels, GameProperties properties,
                Clock clock, ObservationRegistry observations) {
        this.rooms = rooms;
        this.levels = levels;
        this.properties = properties;
        this.clock = clock;
        this.observations = observations;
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

    public StartResult start(Room room, String playerId, LevelChoice choice, GameMode mode) {
        if (!room.isHost(playerId)) return new StartResult.NotHost(); // cheap check first: non-hosts cause no database work
        String locale = properties.defaultLocale();
        // I/O, outside the room's lock
        Optional<Level> level = switch (choice) {
            case LevelChoice.Random(var difficulty) -> levels.randomLevel(difficulty, today(), locale);
            case LevelChoice.Daily(var date) when new DailyWeek(today()).contains(date) -> levels.dailyLevel(date, locale);
            case LevelChoice.Daily _ -> Optional.empty();
        };
        if (level.isEmpty()) {
            return switch (choice) {
                case LevelChoice.Random _ -> new StartResult.NoLevel();
                case LevelChoice.Daily _ -> new StartResult.NoDaily();
            };
        }
        return room.start(playerId, level.get(), mode); // re-checked under the lock: the host may have left meanwhile
    }

    public WeekOfDailies dailiesOfThisWeek() {
        LocalDate today = today();
        return new WeekOfDailies(today, levels.dailiesOfWeek(today));
    }

    public ClickOutcome click(Room room, String playerId, Point point) {
        // Timed here, at the domain's boundary: the span includes waiting for the room's lock,
        // so a queue of clicks shows up as a staircase of spans while Room stays plain Java.
        return Observation.createNotStarted("game.room.click", observations)
                .contextualName("room click (includes lock wait)")
                .observe(() -> room.click(playerId, point));
    }

    public GiveUpResult giveUp(Room room, String playerId) {
        return room.giveUp(playerId);
    }

    /** Ends every round whose time has run out. Each one is returned once, for the caller to announce. */
    public List<EndedRound> endExpiredRounds() {
        List<EndedRound> ended = new ArrayList<>();
        for (Room room : rooms.all()) {
            room.endIfTimeUp().ifPresent(result -> ended.add(new EndedRound(room, result)));
        }
        return ended;
    }

    public DisconnectResult leave(Room room, String playerId) {
        return room.disconnect(playerId);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), properties.daily().zone());
    }
}
