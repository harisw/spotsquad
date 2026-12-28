package com.hiddenobject.game.web;

import com.hiddenobject.game.application.GameService;
import com.hiddenobject.session.SessionKeys;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/rooms")
class RoomController {
    private final GameService game;

    RoomController(GameService game) {
        this.game = game;
    }

    record RoomCreated(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    // hidden: springdoc would otherwise publish the session attribute as a required query parameter
    RoomCreated create(@RequestParam(defaultValue = "false") boolean solo,
                       @Parameter(hidden = true) @SessionAttribute(name = SessionKeys.PLAYER_ID, required = false) String playerId) {
        if (playerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Choose a nickname first");
        }
        return new RoomCreated(game.createRoom(solo));
    }
}
