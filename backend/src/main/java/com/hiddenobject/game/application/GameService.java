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
    private final RoomStore rooms;
    private final LevelCatalog levels;
    private final GameProperties properties;
    private final Clock clock;
    private final ObservationRegistry observations;

    GameService(RoomStore rooms, LevelCatalog levels, GameProperties properties,
                Clock clock, ObservationRegistry observations) {
        this.rooms = rooms;
        this.levels = levels;
        this.properties = properties;
        this.clock = clock;
        this.observations = observations;
    }

    /** Returns the new room's code. */
    public String createRoom() {
        return rooms.create();
    }

    /** Empty if there is no such room, or it expired. The same holds for every command below. */
    public Optional<JoinResult> join(String code, Player player) {
        return rooms.update(code, room -> room.join(player));
    }

    public Optional<StartResult> start(String code, String playerId, LevelChoice choice, GameMode mode) {
        Optional<Boolean> isHost = rooms.read(code, room -> room.isHost(playerId));
        if (isHost.isEmpty()) return Optional.empty();
        if (!isHost.get()) return Optional.of(new StartResult.NotHost()); // cheap check first: non-hosts cause no database work
        String locale = properties.defaultLocale();
        // I/O, outside the room's update
        Optional<Level> level = switch (choice) {
            case LevelChoice.Random(var difficulty) -> levels.findRandomLevel(difficulty, today(), locale);
            case LevelChoice.Daily(var date) when new DailyWeek(today()).contains(date) -> levels.findDailyLevel(date, locale);
            case LevelChoice.Daily _ -> Optional.empty();
        };
        if (level.isEmpty()) {
            return Optional.of(switch (choice) {
                case LevelChoice.Random _ -> new StartResult.NoLevel();
                case LevelChoice.Daily _ -> new StartResult.NoDaily();
            });
        }
        return rooms.update(code, room -> room.start(playerId, level.get(), mode)); // re-checked: the host may have left meanwhile
    }

    public WeekOfDailies getDailiesOfThisWeek() {
        LocalDate today = today();
        return new WeekOfDailies(today, levels.findDailiesOfWeek(today));
    }

    public Optional<ClickOutcome> click(String code, String playerId, Point point) {
        // Timed here, at the domain's boundary: the span includes loading and saving the room, and any retry
        // after another replica saved it first, while Room stays plain Java.
        return Observation.createNotStarted("game.room.click", observations)
                .contextualName("room click (includes load, save and retries)")
                .observe(() -> rooms.update(code, room -> room.click(playerId, point)));
    }

    public Optional<GiveUpResult> giveUp(String code, String playerId) {
        return rooms.update(code, room -> room.giveUp(playerId));
    }

    /**
     * Ends every round whose time has run out. Every replica calls this, and each round is returned once, by the
     * replica whose save won: on the others the round is already over, and endIfTimeUp finds nothing to end.
     */
    public List<EndedRound> endExpiredRounds() {
        List<EndedRound> ended = new ArrayList<>();
        for (String code : rooms.findCodesPastDeadline(clock.instant())) {
            rooms.update(code, Room::endIfTimeUp).flatMap(result -> result)
                    .ifPresent(result -> ended.add(new EndedRound(code, result)));
        }
        return ended;
    }

    public Optional<DisconnectResult> leave(String code, String playerId) {
        return rooms.update(code, room -> room.disconnect(playerId));
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), properties.daily().zone());
    }
}
