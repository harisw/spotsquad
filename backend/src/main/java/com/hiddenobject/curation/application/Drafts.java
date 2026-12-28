package com.hiddenobject.curation.application;

import com.hiddenobject.catalog.importer.BundleFiles;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The drafts bucket: every recent run, and its levels until someone has reviewed them. */
public interface Drafts {

    /**
     * @param waitingLevels    those whose draft is still there
     * @param rejectedPictures how many pictures are kept of each level the pipeline rejected
     */
    record SavedRun(Run run, Set<String> waitingLevels, Map<String, Integer> rejectedPictures) {}

    /** Newest first. */
    List<SavedRun> findRuns();

    Optional<SavedRun> findRun(String runId);

    Optional<DraftManifest> findManifest(String runId, String level);

    Optional<byte[]> findPreview(String runId, String level);

    /** @param number counts from 1 */
    Optional<byte[]> findRejectedPicture(String runId, String level, int number);

    Optional<BundleFiles> findBundle(String runId, String level);

    /** Copies the bundle to where approved ones are kept. The preview stays behind. */
    void copyToApproved(String runId, String level);

    /** The names of the levels kept there, whether or not they are in the game. */
    Set<String> findApproved();

    Optional<BundleFiles> findApprovedBundle(String level);

    void deleteApproved(String level);

    /** Deletes the level's folder, and nothing else of the run. */
    void delete(String runId, String level);
}
