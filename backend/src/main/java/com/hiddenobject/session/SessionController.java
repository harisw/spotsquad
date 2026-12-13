package com.hiddenobject.session;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/session")
class SessionController {

    record CreateSessionRequest(@NotBlank @Size(max = 20) String nickname) {}
    record SessionResponse(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String playerId,
                           @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String nickname) {}

    @PostMapping
    SessionResponse create(@Valid @RequestBody CreateSessionRequest request, HttpServletRequest http) {
        HttpSession session = http.getSession(true);
        http.changeSessionId();

        String playerId = (String) session.getAttribute(SessionKeys.PLAYER_ID);
        if (playerId == null) {
            playerId = UUID.randomUUID().toString();
            session.setAttribute(SessionKeys.PLAYER_ID, playerId);
        }
        String nickname = request.nickname().strip();
        session.setAttribute(SessionKeys.NICKNAME, nickname);
        return new SessionResponse(playerId, nickname);
    }
}
