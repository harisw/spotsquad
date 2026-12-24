package com.hiddenobject.catalog.importer;

import java.io.IOException;
import java.util.List;

/** Where approved bundles are read from: a local folder, or the private R2 bucket. */
interface BundleSource {
    /** Every complete bundle (one with a manifest), sorted, so an import is repeatable. */
    List<String> findLevels() throws IOException;

    BundleFiles read(String level) throws IOException;
}
