package com.hiddenobject.catalog.importer;

import java.io.IOException;

/**
 * Where players load scene pictures from: a local folder the frontend serves, or the public R2 bucket.
 * Publishing can't join a database transaction, so it happens first and must be safe to repeat.
 */
interface SceneStore {
    /** Stores the picture as {@code fileName} and returns the URL players load it from. */
    String publish(String fileName, byte[] png) throws IOException;
}
