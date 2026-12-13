package com.hiddenobject.game.ws.protocol;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ProtocolSchemaTest {
    private static final Path GENERATED = Path.of("../frontend/src/game/generated"); // tests run from backend/

    @Test
    void committedSchemasMatchTheJavaProtocol() throws IOException {
        for (Class<?> root : ProtocolSchemas.ROOTS) {
            Path file = GENERATED.resolve(root.getSimpleName() + ".json");
            assertThat(file).as("Run ./gradlew generateProtocolSchema to create %s", file).exists();

            String committed = Files.readString(file).replace("\r\n", "\n"); // Git on Windows may check out CRLF
            assertThat(committed)
                    .as("%s is out of date. Run ./gradlew generateProtocolSchema and commit the result", file)
                    .isEqualTo(ProtocolSchemas.generate(root));
        }
    }
}