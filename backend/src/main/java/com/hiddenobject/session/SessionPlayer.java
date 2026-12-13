package com.hiddenobject.session;

import java.util.Map;
import java.util.Optional;

/** Who the player is, as SessionController stored it in the HTTP session. */
public record SessionPlayer(String id, String nickname) {

    /** Reads the player from session attributes; empty until they have chosen a nickname. */
    public static Optional<SessionPlayer> from(Map<String, ?> attributes) {
        if (attributes.get(SessionKeys.PLAYER_ID) instanceof String id
                && attributes.get(SessionKeys.NICKNAME) instanceof String nickname) {
            return Optional.of(new SessionPlayer(id, nickname));
        }
        return Optional.empty();
    }
}
