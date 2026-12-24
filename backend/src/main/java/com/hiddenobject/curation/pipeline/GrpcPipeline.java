package com.hiddenobject.curation.pipeline;

import com.hiddenobject.curation.application.Pipeline;
import com.hiddenobject.curation.application.StartRunResult;
import com.hiddenobject.pipeline.v1.LevelPipelineServiceGrpc;
import com.hiddenobject.pipeline.v1.ListStylesRequest;
import com.hiddenobject.pipeline.v1.ListThemesRequest;
import com.hiddenobject.pipeline.v1.StartRunRequest;
import com.hiddenobject.pipeline.v1.WatchRunRequest;
import com.hiddenobject.pipeline.v1.WatchRunResponse;
import io.grpc.Channel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** The pipeline over gRPC (contracts/pipeline/v1). Every call has a deadline: the admin pages must never hang on it. */
class GrpcPipeline implements Pipeline {
    private static final Logger log = LoggerFactory.getLogger(GrpcPipeline.class);
    private static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration START_TIMEOUT = Duration.ofSeconds(15); // it reads and writes the drafts bucket first
    private static final Duration WATCH_TIMEOUT = Duration.ofMinutes(31); // a little longer than the browser's stream

    private final LevelPipelineServiceGrpc.LevelPipelineServiceBlockingStub calls;
    private final LevelPipelineServiceGrpc.LevelPipelineServiceStub streams;
    private final Tracer tracer;

    GrpcPipeline(Channel channel, Tracer tracer) {
        this.calls = LevelPipelineServiceGrpc.newBlockingStub(channel);
        this.streams = LevelPipelineServiceGrpc.newStub(channel);
        this.tracer = tracer;
    }

    @Override
    public List<String> getThemes() {
        try {
            return List.copyOf(calls.withDeadlineAfter(ANSWER_TIMEOUT)
                    .listThemes(ListThemesRequest.getDefaultInstance()).getThemesList());
        } catch (StatusRuntimeException e) {
            throw new PipelineUnavailableException(e);
        }
    }

    @Override
    public List<String> getStyles() {
        try {
            return List.copyOf(calls.withDeadlineAfter(ANSWER_TIMEOUT)
                    .listStyles(ListStylesRequest.getDefaultInstance()).getStylesList());
        } catch (StatusRuntimeException e) {
            throw new PipelineUnavailableException(e);
        }
    }

    @Override
    public StartRunResult start(RunRequest request) {
        // TracingConfig keeps every trace whose name starts with "curation ", so each run has one.
        // Not an Observation: that names its span only at the end, when the sampler has long decided.
        Span span = tracer.spanBuilder().name("curation start run").tag("run.id", request.runId()).start();
        try (var scope = tracer.withSpan(span)) {
            return callStartRun(request);
        } finally {
            span.end();
        }
    }

    private StartRunResult callStartRun(RunRequest request) {
        try {
            var response = calls.withDeadlineAfter(START_TIMEOUT).startRun(StartRunRequest.newBuilder()
                    .setRunId(request.runId())
                    .setTheme(request.theme())
                    .setStyle(request.style())
                    .setLevels(request.levels())
                    .setSeed(request.seed())
                    .setDifficulty(request.difficulty())
                    .build());
            return new StartRunResult.Started(RunMapper.toRun(response.getRun()));
        } catch (StatusRuntimeException e) {
            return switch (e.getStatus().getCode()) {
                case RESOURCE_EXHAUSTED -> new StartRunResult.QueueFull(String.valueOf(e.getStatus().getDescription()));
                case INVALID_ARGUMENT -> new StartRunResult.Refused(String.valueOf(e.getStatus().getDescription()));
                default -> {
                    log.warn("The pipeline didn't start run {}", request.runId(), e);
                    yield new StartRunResult.Unavailable();
                }
            };
        }
    }

    @Override
    public Subscription watch(String runId, RunListener listener) {
        var watcher = new Watcher(listener);
        streams.withDeadlineAfter(WATCH_TIMEOUT).watchRun(WatchRunRequest.newBuilder().setRunId(runId).build(), watcher);
        return watcher;
    }

    private static final class Watcher implements ClientResponseObserver<WatchRunRequest, WatchRunResponse>, Subscription {
        private final RunListener listener;
        private final AtomicReference<ClientCallStreamObserver<WatchRunRequest>> call = new AtomicReference<>();

        Watcher(RunListener listener) {
            this.listener = listener;
        }

        @Override
        public void beforeStart(ClientCallStreamObserver<WatchRunRequest> call) {
            this.call.set(call);
        }

        @Override
        public void onNext(WatchRunResponse response) {
            listener.changed(RunMapper.toRun(response.getRun()));
        }

        @Override
        public void onError(Throwable error) {
            switch (Status.fromThrowable(error).getCode()) {
                case CANCELLED -> { } // by us: nobody listens any more
                case DEADLINE_EXCEEDED -> listener.ended();
                default -> {
                    log.warn("Lost the pipeline while watching a run", error);
                    listener.unavailable();
                }
            }
        }

        @Override
        public void onCompleted() {
            listener.ended();
        }

        @Override
        public void cancel() {
            call.get().cancel("nobody watches any more", null); // beforeStart ran before watch returned
        }
    }
}
