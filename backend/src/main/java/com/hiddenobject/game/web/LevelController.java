package com.hiddenobject.game.web;

import com.hiddenobject.game.application.GameService;
import com.hiddenobject.session.SessionKeys;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/levels")
class LevelController {
    private final GameService game;

    LevelController(GameService game) {
        this.game = game;
    }

    record ReportRequest(@NotBlank @Size(max = 500) String reason) {}

    @PostMapping("/{levelId}/reports")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void report(@PathVariable long levelId, @Valid @RequestBody ReportRequest request,
                @Parameter(hidden = true) @SessionAttribute(name = SessionKeys.PLAYER_ID, required = false) String playerId) {
        if (playerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Choose a nickname first");
        }
        if (!game.reportLevel(levelId, playerId, request.reason().strip())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This level isn't in the game any more");
        }
    }
}
