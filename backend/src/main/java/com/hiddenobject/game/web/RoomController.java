package com.hiddenobject.game.web;

import com.hiddenobject.game.application.RoomRegistry;
import com.hiddenobject.session.SessionKeys;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/rooms")
class RoomController {
    private final RoomRegistry rooms;

    RoomController(RoomRegistry rooms) {
        this.rooms = rooms;
    }

    record RoomCreated(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    // hidden: springdoc would otherwise publish the session attribute as a required query parameter
    RoomCreated create(@Parameter(hidden = true) @SessionAttribute(name = SessionKeys.PLAYER_ID, required = false) String playerId) {
        if (playerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Choose a nickname first");
        }
        return new RoomCreated(rooms.create().code());
    }
}
