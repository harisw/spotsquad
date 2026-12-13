package com.hiddenobject.game.ws.protocol;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ServerMessageWireTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void errorCodesKeepTheirLowercaseWireNames() {
        String wire = json.writerFor(ServerMessage.class)
                .writeValueAsString(new ServerMessage.ErrorMessage(ServerMessage.ErrorCode.NOT_HOST));

        assertThat(wire).isEqualTo("{\"type\":\"error\",\"code\":\"not_host\"}"); // what clients already parse
    }
}
