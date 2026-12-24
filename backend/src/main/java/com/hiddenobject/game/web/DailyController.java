package com.hiddenobject.game.web;

import com.hiddenobject.game.application.GameService;
import com.hiddenobject.game.application.WeekOfDailies;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/dailies")
class DailyController {
    private final GameService game;

    DailyController(GameService game) {
        this.game = game;
    }

    /** {@code today} is the server's day: the browser may already be in tomorrow. */
    record DailiesOfWeek(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate today,
                         @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Daily> dailies) {}

    record Daily(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate date,
                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int difficulty,
                 @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String theme) {}

    @GetMapping
    DailiesOfWeek ofThisWeek() {
        WeekOfDailies week = game.getDailiesOfThisWeek();
        List<Daily> dailies = week.dailies().stream()
                .map(daily -> new Daily(daily.date(), daily.difficulty().number(), daily.theme()))
                .toList();
        return new DailiesOfWeek(week.today(), dailies);
    }
}
