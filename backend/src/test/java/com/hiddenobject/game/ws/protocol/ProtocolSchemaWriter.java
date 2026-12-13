package com.hiddenobject.game.ws.protocol;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Run through ./gradlew generateProtocolSchema: writes one schema file per protocol root. */
public final class ProtocolSchemaWriter {
    public static void main(String[] args) throws IOException {
        Path target = Path.of(args[0]);
        Files.createDirectories(target);
        for (Class<?> root : ProtocolSchemas.ROOTS) {
            Path file = target.resolve(root.getSimpleName() + ".json");
            Files.writeString(file, ProtocolSchemas.generate(root));
            System.out.println("wrote " + file);
        }
    }
}