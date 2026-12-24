package com.hiddenobject.curation.application;

import java.util.List;

/** The level pipeline: the service that makes levels. */
public interface Pipeline {

    /** @throws PipelineUnavailableException when it doesn't answer */
    List<String> getThemes();

    /** @throws PipelineUnavailableException when it doesn't answer */
    List<String> getStyles();

    /** Queues the run: the pipeline makes one at a time. The id of an unfinished run continues that one. */
    StartRunResult start(RunRequest request);

    /** Follows a run until it ends. Returns at once; the listener is called from another thread. */
    Subscription watch(String runId, RunListener listener);

    /** @param style empty: the pipeline picks a random one for each level */
    record RunRequest(String runId, String theme, String style, int levels, long seed, int difficulty) {}

    interface RunListener {
        void changed(Run run);

        /** The run is over, or watching took too long: look again if you still want to know. */
        void ended();

        void unavailable();
    }

    interface Subscription {
        void cancel();
    }

    class PipelineUnavailableException extends RuntimeException {
        public PipelineUnavailableException(Throwable cause) {
            super("the pipeline doesn't answer", cause);
        }
    }
}
