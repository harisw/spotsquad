package com.hiddenobject.game.ws.protocol;

import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServerMessageWireTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void errorCodesKeepTheirLowercaseWireNames() {
        String wire = json.writerFor(ServerMessage.class)
                .writeValueAsString(new ServerMessage.ErrorMessage(ServerMessage.ErrorCode.NOT_HOST));

        assertThat(wire).isEqualTo("{\"type\":\"error\",\"code\":\"not_host\"}"); // what clients already parse
    }

    @Test
    void aPingIsOnlyItsType() {
        String wire = json.writerFor(ServerMessage.class).writeValueAsString(new ServerMessage.Ping());

        assertThat(wire).isEqualTo("{\"type\":\"ping\"}");
    }

    @Test
    void aStartWithoutAModeIsRefused() {
        assertThatThrownBy(() -> json.readValue("{\"type\":\"start\",\"difficulty\":2}", ClientMessage.class))
                .isInstanceOf(JacksonException.class); // the handler answers it with bad_message
    }
}
