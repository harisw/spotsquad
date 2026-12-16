package com.hiddenobject.catalog.importer;

/**
 * One bundle as three byte arrays, wherever it came from. The importer checks and stores these,
 * so it reads the same for a folder and for R2.
 */
public record BundleFiles(byte[] manifest, byte[] answer, byte[] scene) {}
