package com.hiddenobject.curation.pipeline;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Timestamp;
import com.google.protobuf.util.JsonFormat;
import com.hiddenobject.curation.application.Run;
import com.hiddenobject.pipeline.v1.Level;
import com.hiddenobject.pipeline.v1.LevelStatus;
import com.hiddenobject.pipeline.v1.RunStatus;

import java.time.Duration;
import java.time.Instant;

/** The contract's Run as ours. It arrives as a gRPC message, and as protobuf JSON in run.json. */
final class RunMapper {
    // A newer pipeline may add fields.
    private static final JsonFormat.Parser JSON = JsonFormat.parser().ignoringUnknownFields();

    private RunMapper() {}

    static Run fromJson(String json) {
        var message = com.hiddenobject.pipeline.v1.Run.newBuilder();
        try {
            JSON.merge(json, message);
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException("run.json is not a run", e);
        }
        return toRun(message.build());
    }

    static Run toRun(com.hiddenobject.pipeline.v1.Run run) {
        return new Run(run.getRunId(), status(run.getStatus()), run.getTheme(), run.getStyle(),
                run.getDifficulty(), run.getSeed(),
                run.getLevelsList().stream().map(RunMapper::level).toList(),
                run.getError(), run.getTraceId(), instant(run.getCreatedAt()));
    }

    private static Run.Level level(Level level) {
        var calls = level.getCallsList().stream()
                .map(call -> new Run.ModelCall(call.getCapability(), call.getProvider(), call.getModel(),
                        Duration.ofMillis(call.getDurationMs())))
                .toList();
        return new Run.Level(level.getName(), level.getStyle(), status(level.getStatus()), level.getError(), calls);
    }

    private static Run.Status status(RunStatus status) {
        return switch (status) {
            case RUN_STATUS_QUEUED -> Run.Status.QUEUED;
            case RUN_STATUS_RUNNING -> Run.Status.RUNNING;
            case RUN_STATUS_SUCCEEDED -> Run.Status.SUCCEEDED;
            case RUN_STATUS_FAILED -> Run.Status.FAILED;
            case RUN_STATUS_UNSPECIFIED, UNRECOGNIZED -> throw new IllegalArgumentException("unknown run status " + status);
        };
    }

    private static Run.LevelStatus status(LevelStatus status) {
        return switch (status) {
            case LEVEL_STATUS_PENDING -> Run.LevelStatus.PENDING;
            case LEVEL_STATUS_RUNNING -> Run.LevelStatus.RUNNING;
            case LEVEL_STATUS_BUILT -> Run.LevelStatus.BUILT;
            case LEVEL_STATUS_REJECTED -> Run.LevelStatus.REJECTED;
            case LEVEL_STATUS_FAILED -> Run.LevelStatus.FAILED;
            case LEVEL_STATUS_UNSPECIFIED, UNRECOGNIZED -> throw new IllegalArgumentException("unknown level status " + status);
        };
    }

    private static Instant instant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
