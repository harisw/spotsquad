package com.hiddenobject.catalog.importer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Bundles in a folder, one subfolder per level: tests, and offline work with pipeline/approved. */
class FolderBundleSource implements BundleSource {
    private final Path root;

    FolderBundleSource(Path root) {
        this.root = root;
    }

    @Override
    public List<String> findLevels() throws IOException {
        try (var folders = Files.list(root)) {
            return folders.filter(folder -> Files.isRegularFile(folder.resolve("manifest.json")))
                    .map(folder -> folder.getFileName().toString())
                    .sorted()
                    .toList();
        }
    }

    @Override
    public BundleFiles read(String level) throws IOException {
        Path folder = root.resolve(level);
        return new BundleFiles(
                Files.readAllBytes(folder.resolve("manifest.json")),
                Files.readAllBytes(folder.resolve("answer.json")),
                Files.readAllBytes(folder.resolve("scene.png")));
    }
}
