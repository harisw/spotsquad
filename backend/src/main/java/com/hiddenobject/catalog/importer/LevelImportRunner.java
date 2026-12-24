package com.hiddenobject.catalog.importer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/** Imports every bundle in the source, then stops the application: an import is a job, not a server. */
@Component
@ConditionalOnProperty("catalog.import-from")
class LevelImportRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(LevelImportRunner.class);

    private final LevelImporter importer;
    private final BundleSource bundles;
    private final ConfigurableApplicationContext context;

    LevelImportRunner(LevelImporter importer, BundleSource bundles, ConfigurableApplicationContext context) {
        this.importer = importer;
        this.bundles = bundles;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        List<String> levels = bundles.findLevels();
        for (String level : levels) {
            importer.importBundle(bundles.read(level));
        }
        log.info("Imported {} levels", levels.size());
        System.exit(SpringApplication.exit(context));
    }
}
