package com.hiddenobject.game.application;

import com.hiddenobject.game.domain.Room;
import com.hiddenobject.game.domain.RoundResult;

/** A round that ended by itself, so there is no player's command to answer with the news. */
public record EndedRound(Room room, RoundResult result) {
}
