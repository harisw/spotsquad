package com.hiddenobject.curation.pipeline;

import com.hiddenobject.curation.application.Pipeline;
import com.hiddenobject.curation.application.Pipeline.RunRequest;
import com.hiddenobject.curation.application.Run;
import com.hiddenobject.curation.application.StartRunResult;
import com.hiddenobject.pipeline.v1.Level;
import com.hiddenobject.pipeline.v1.LevelPipelineServiceGrpc;
import com.hiddenobject.pipeline.v1.LevelStatus;
import com.hiddenobject.pipeline.v1.ListStylesRequest;
import com.hiddenobject.pipeline.v1.ListStylesResponse;
import com.hiddenobject.pipeline.v1.ListThemesRequest;
import com.hiddenobject.pipeline.v1.ListThemesResponse;
import com.hiddenobject.pipeline.v1.ModelCall;
import com.hiddenobject.pipeline.v1.RunStatus;
import com.hiddenobject.pipeline.v1.StartRunRequest;
import com.hiddenobject.pipeline.v1.StartRunResponse;
import com.hiddenobject.pipeline.v1.WatchRunRequest;
import com.hiddenobject.pipeline.v1.WatchRunResponse;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The client against a real gRPC server with scripted answers. */
class GrpcPipelineTest {
    private final FakeService service = new FakeService();
    private Server server;
    private ManagedChannel channel;
    private Pipeline pipeline;

    @BeforeEach
    void start() throws IOException {
        server = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create()).addService(service).build().start();
        channel = Grpc.newChannelBuilder("localhost:" + server.getPort(), InsecureChannelCredentials.create()).build();
        pipeline = new GrpcPipeline(channel, Tracer.NOOP);
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void readsThemesAndRuns() {
        assertThat(pipeline.getThemes()).containsExactly("market", "park");
        assertThat(pipeline.getStyles()).containsExactly("animated-3d");

        var started = (StartRunResult.Started) start("daily-2026-12-19");
        assertThat(started.run().status()).isEqualTo(Run.Status.QUEUED);
        assertThat(started.run().dailyDate()).hasValueSatisfying(date -> assertThat(date).hasToString("2026-12-19"));
        assertThat(started.run().levels()).singleElement().satisfies(level -> {
            assertThat(level.status()).isEqualTo(Run.LevelStatus.BUILT);
            assertThat(level.style()).isEqualTo("animated-3d"); // the service echoes what was asked
            assertThat(level.calls()).singleElement().extracting(Run.ModelCall::model).isEqualTo("flux");
        });
    }

    @Test
    void refusalsAreResultsNotExceptions() {
        service.failure = Status.RESOURCE_EXHAUSTED.withDescription("10 runs");
        assertThat(start("manual-1")).isEqualTo(new StartRunResult.QueueFull("10 runs"));
        service.failure = Status.INVALID_ARGUMENT.withDescription("no theme 'moon'");
        assertThat(start("manual-1")).isEqualTo(new StartRunResult.Refused("no theme 'moon'"));
    }

    @Test
    void aPipelineThatIsDownIsReportedAsThat() throws InterruptedException {
        server.shutdownNow().awaitTermination();
        assertThat(start("manual-1")).isEqualTo(new StartRunResult.Unavailable());
        assertThatThrownBy(pipeline::getThemes).isInstanceOf(Pipeline.PipelineUnavailableException.class);
        var events = new Events();
        pipeline.watch("manual-1", events);
        assertThat(events.next()).isEqualTo("unavailable");
    }

    @Test
    void watchesUntilTheRunEnds() throws InterruptedException {
        var events = new Events();
        pipeline.watch("manual-1", events);
        service.watcher().onNext(WatchRunResponse.newBuilder().setRun(run("manual-1", RunStatus.RUN_STATUS_RUNNING, "")).build());
        service.watcher().onCompleted();
        assertThat(List.of(events.next(), events.next())).containsExactly("RUNNING", "ended");
    }

    @Test
    void cancellingClosesTheStreamInThePipelineToo() throws InterruptedException {
        var subscription = pipeline.watch("manual-1", new Events());
        service.watcher();
        subscription.cancel();
        assertThat(service.cancelled.await(5, TimeUnit.SECONDS)).isTrue();
    }

    private StartRunResult start(String runId) {
        return pipeline.start(new RunRequest(runId, "market", "animated-3d", 1, 7, 2));
    }

    private static com.hiddenobject.pipeline.v1.Run run(String id, RunStatus status, String style) {
        return com.hiddenobject.pipeline.v1.Run.newBuilder().setRunId(id).setStatus(status).setTheme("market")
                .addLevels(Level.newBuilder().setName(id + "-001").setStyle(style).setStatus(LevelStatus.LEVEL_STATUS_BUILT)
                        .addCalls(ModelCall.newBuilder().setCapability("image").setProvider("cloudflare").setModel("flux")))
                .build();
    }

    private static final class Events implements Pipeline.RunListener {
        private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();

        @Override public void changed(Run run) { queue.add(run.status().name()); }
        @Override public void ended() { queue.add("ended"); }
        @Override public void unavailable() { queue.add("unavailable"); }

        String next() throws InterruptedException {
            return String.valueOf(queue.poll(10, TimeUnit.SECONDS));
        }
    }

    private static final class FakeService extends LevelPipelineServiceGrpc.LevelPipelineServiceImplBase {
        private final BlockingQueue<StreamObserver<WatchRunResponse>> watchers = new LinkedBlockingQueue<>();
        private final CountDownLatch cancelled = new CountDownLatch(1);
        private StreamObserver<WatchRunResponse> watcher;
        private volatile Status failure = Status.OK;

        StreamObserver<WatchRunResponse> watcher() throws InterruptedException {
            if (watcher == null) watcher = watchers.poll(5, TimeUnit.SECONDS);
            return watcher;
        }

        @Override
        public void listThemes(ListThemesRequest request, StreamObserver<ListThemesResponse> response) {
            response.onNext(ListThemesResponse.newBuilder().addThemes("market").addThemes("park").build());
            response.onCompleted();
        }

        @Override
        public void listStyles(ListStylesRequest request, StreamObserver<ListStylesResponse> response) {
            response.onNext(ListStylesResponse.newBuilder().addStyles("animated-3d").build());
            response.onCompleted();
        }

        @Override
        public void startRun(StartRunRequest request, StreamObserver<StartRunResponse> response) {
            if (!failure.isOk()) {
                response.onError(failure.asRuntimeException());
                return;
            }
            response.onNext(StartRunResponse.newBuilder().setRun(run(request.getRunId(), RunStatus.RUN_STATUS_QUEUED, request.getStyle())).build());
            response.onCompleted();
        }

        @Override
        public void watchRun(WatchRunRequest request, StreamObserver<WatchRunResponse> response) {
            ((ServerCallStreamObserver<WatchRunResponse>) response).setOnCancelHandler(cancelled::countDown);
            watchers.add(response);
        }
    }
}
