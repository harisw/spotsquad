package com.hiddenobject.catalog.importer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Scenes in a folder: frontend/public/levels in development, served by Next.js at /levels. */
class FolderSceneStore implements SceneStore {
    private final Path dir;
    private final String baseUrl;

    FolderSceneStore(Path dir, String baseUrl) {
        this.dir = dir;
        this.baseUrl = baseUrl;
    }

    @Override
    public String publish(String fileName, byte[] png) throws IOException {
        Files.createDirectories(dir);
        Files.write(dir.resolve(fileName), png);
        return baseUrl + "/" + fileName;
    }
}
