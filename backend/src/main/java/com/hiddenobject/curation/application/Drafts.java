package com.hiddenobject.curation.application;

import com.hiddenobject.catalog.importer.BundleFiles;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The drafts bucket: every recent run, and its levels until someone has reviewed them. */
public interface Drafts {

    /** @param waiting the names of the levels whose draft is still there */
    record SavedRun(Run run, Set<String> waiting) {}

    /** Newest first. */
    List<SavedRun> runs();

    Optional<SavedRun> run(String runId);

    Optional<DraftManifest> manifest(String runId, String level);

    Optional<byte[]> preview(String runId, String level);

    Optional<BundleFiles> bundle(String runId, String level);

    /** Copies the bundle to where approved ones are kept. The preview stays behind. */
    void copyToApproved(String runId, String level);

    /** The names of the levels kept there, whether or not they are in the game. */
    Set<String> approved();

    Optional<BundleFiles> approvedBundle(String level);

    /** Deletes the level's folder, and nothing else of the run. */
    void delete(String runId, String level);
}
