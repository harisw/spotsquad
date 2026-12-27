package com.hiddenobject.game.ws.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.hiddenobject.game.domain.GameMode;

import java.time.LocalDate;
import java.util.Objects;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ClientMessage.Start.class, name = "start"),
        @JsonSubTypes.Type(value = ClientMessage.StartDaily.class, name = "start_daily"),
        @JsonSubTypes.Type(value = ClientMessage.Click.class, name = "click"),
        @JsonSubTypes.Type(value = ClientMessage.Hint.class, name = "hint"),
        @JsonSubTypes.Type(value = ClientMessage.GiveUp.class, name = "give_up"),
})
public sealed interface ClientMessage {
    record Start(int difficulty, GameMode mode) implements ClientMessage {
        public Start {
            Objects.requireNonNull(mode, "mode"); // Jackson passes null when the field is missing
        }
    }
    /** Not a variant of Start: a daily puzzle comes with its own difficulty. */
    record StartDaily(LocalDate date, GameMode mode) implements ClientMessage {
        public StartDaily {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(mode, "mode");
        }
    }
    record Click(double x, double y) implements ClientMessage {}
    record Hint() implements ClientMessage {}
    record GiveUp() implements ClientMessage {}
}
