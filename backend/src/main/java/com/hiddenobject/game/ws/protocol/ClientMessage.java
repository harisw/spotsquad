package com.hiddenobject.game.ws.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ClientMessage.Start.class, name = "start"),
        @JsonSubTypes.Type(value = ClientMessage.Click.class, name = "click"),
})
public sealed interface ClientMessage {
    record Start() implements ClientMessage {}
    record Click(double x, double y) implements ClientMessage {}
}
