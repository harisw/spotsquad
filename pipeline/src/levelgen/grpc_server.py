"""The pipeline as a gRPC service: the second way in, next to the command line.

StartRun answers at once and a background thread works through the queue, one run at a time: the
models' rate limits leave nothing to win with two.
The contract is contracts/pipeline/v1/pipeline.proto.
"""

import os
import re
import shutil
import signal
import threading
import time
from collections import deque
from collections.abc import Callable, Generator, Iterator, Mapping, Sequence
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack, contextmanager
from functools import partial
from importlib.metadata import version
from pathlib import Path
from typing import Annotated

import grpc
import typer
import yaml
from google.protobuf import json_format
from grpc_health.v1 import health, health_pb2, health_pb2_grpc
from opentelemetry import context as otel_context
from opentelemetry import trace
from opentelemetry.exporter.otlp.proto.http.trace_exporter import OTLPSpanExporter
from opentelemetry.instrumentation.grpc import filters, server_interceptor
from opentelemetry.instrumentation.httpx import HTTPXClientInstrumentor
from opentelemetry.sdk.trace import TracerProvider
from opentelemetry.sdk.trace.export import BatchSpanProcessor
from pydantic import ValidationError
from structlog.contextvars import bound_contextvars

from levelgen.adapters.r2_store import R2DraftStore, r2_client
from levelgen.application.bundle import LevelInfo, RunInfo
from levelgen.application.level import Built, Rejected
from levelgen.application.ports import (
    Detector,
    DraftStore,
    ImageGenerator,
    QuotaExhaustedError,
    Reply,
    RunStoppedError,
)
from levelgen.application.runner import Failed, level_seed, run_level
from levelgen.domain.difficulty import DIFFICULTIES
from levelgen.domain.style import Style, load_styles, random_style
from levelgen.domain.theme import Theme, load_theme
from levelgen.gateway import Keys, load_models, open_models
from levelgen.log import configure_logging, log
from levelgen.pb import pipeline_pb2 as pb
from levelgen.pb import pipeline_pb2_grpc

# Part of folder names and of level slugs, so nothing else may get in (no "../").
RUN_ID = re.compile(r"[a-z0-9]+(-[a-z0-9]+)*")
MAX_RUN_ID = 80
MAX_LEVELS = 10
MAX_RUNS = 10  # in the queue, with the one being made
WORKERS = 16  # each open WatchRun holds one
SHUTDOWN_SECONDS = 25  # Kubernetes kills the pod after 30


class InvalidRunError(ValueError):
    """The request can't be a run."""


class QueueFullError(RuntimeError):
    """MAX_RUNS runs are waiting or running."""


class UnknownRunError(LookupError):
    """No run has this id."""


class WatchedModels:
    """Both model ports for one level: notes who answered each call, and can stop between calls."""

    def __init__(
        self,
        generator: ImageGenerator,
        detector: Detector,
        before: Callable[[], None],
        answered: Callable[[pb.ModelCall], None],
    ) -> None:
        self._generator = generator
        self._detector = detector
        self._before = before
        self._answered = answered

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        return self._ask("image", partial(self._generator.generate, prompt, aspect_ratio))

    def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
        return self._ask("vision", partial(self._detector.detect, png, labels))

    def require_available(self) -> None:
        self._detector.require_available()

    def _ask(self, capability: str, call: Callable[[], Reply]) -> Reply:
        self._before()
        started = time.perf_counter()
        reply = call()
        duration_ms = round((time.perf_counter() - started) * 1000)
        self._answered(
            pb.ModelCall(
                capability=capability,
                provider=reply.provider,
                model=reply.model,
                duration_ms=duration_ms,
                cost_micros=reply.cost_micros,
            )
        )
        return reply


class Runs:
    """Queues, makes and watches runs. The drafts bucket remembers them, also the waiting ones."""

    def __init__(
        self,
        store: DraftStore,
        themes: Mapping[str, Theme],
        styles: Mapping[str, Style],
        generator: ImageGenerator,
        detector: Detector,
        work: Path,
        generator_name: str,
        git_sha: str | None,
    ) -> None:
        self.themes = themes
        self.styles = styles
        self._store = store
        self._generator = generator
        self._detector = detector
        self._work = work
        self._generator_name = generator_name
        self._git_sha = git_sha
        # Guards the fields below and the queued runs themselves. Notified on every change.
        self._changed = threading.Condition()
        # The first one is being made. Each with the trace of whoever asked for it.
        self._queue: deque[tuple[pb.Run, otel_context.Context]] = deque()
        self._working = False
        self._changes = 0
        self._worker: threading.Thread | None = None
        self._stopping = threading.Event()

    def start(self, request: pb.StartRunRequest) -> pb.Run:
        self._check(request)
        with self._changed:
            queued = self._queued(request.run_id)
            if queued is not None:
                return _copy(queued)
            run = self._load(request.run_id)
            if run is None:
                run = _new_run(request, self.styles)
            elif not _can_continue(run):
                return run
            else:
                _reopen(run)
            self._check_still_known(run)
            self._replace_gone_styles(run)
            if len(self._queue) >= MAX_RUNS:
                raise QueueFullError(f"{MAX_RUNS} runs are waiting or running")

            span = trace.get_current_span().get_span_context()
            run.trace_id = trace.format_trace_id(span.trace_id) if span.is_valid else ""
            run.updated_at.GetCurrentTime()
            self._store.save_run(run.run_id, _to_json(run))
            # The run takes the StartRun span along, so the whole run is one trace.
            self._enqueue(run, otel_context.get_current())
            return _copy(run)

    def restore(self) -> None:
        """Queue again what was waiting when the last process stopped. Call it before serving."""
        waiting: list[pb.Run] = []
        for run_id in self._store.run_ids():
            saved = self._store.load_run(run_id)
            if saved is None:
                continue
            try:
                run = _from_json(saved)
            except json_format.ParseError:
                log.exception("run.unreadable", run_id=run_id)
                continue
            if run.status == pb.RUN_STATUS_QUEUED:
                waiting.append(run)
            elif run.status == pb.RUN_STATUS_RUNNING:
                # A process that stops in order puts its run back. This one crashed, and the run may
                # be why: whoever wants it again has to ask, or it could crash and cost forever.
                self._give_up(run, "the pipeline was restarted")
        waiting.sort(key=lambda run: run.created_at.ToNanoseconds())
        for run in waiting:
            try:
                self._check_still_known(run)
                self._replace_gone_styles(run)
            except InvalidRunError as error:
                self._give_up(run, str(error))
                continue
            with self._changed:
                self._enqueue(run, otel_context.get_current())
        log.info("queue.restored", runs=len(waiting))

    def get(self, run_id: str) -> pb.Run:
        with self._changed:
            queued = self._queued(run_id)
            if queued is not None:
                return _copy(queued)
        run = self._load(run_id) if _is_run_id(run_id) else None
        if run is None:
            raise UnknownRunError(f"no run {run_id}")
        return run

    def watch(self, run_id: str, still_wanted: Callable[[], bool]) -> Iterator[pb.Run]:
        """The current state, then each change, until the run ends or nobody listens any more."""
        with self._changed:
            run = self._queued(run_id)
        if run is None:
            yield self.get(run_id)
            return
        seen = -1
        while still_wanted():
            with self._changed:
                if self._changes == seen:
                    self._changed.wait(timeout=1)  # then look whether it's still wanted
                if self._changes == seen:
                    continue
                seen = self._changes
                snapshot = _copy(run)
            yield snapshot
            if snapshot.status in (pb.RUN_STATUS_SUCCEEDED, pb.RUN_STATUS_FAILED):
                return

    def stop(self) -> None:
        """Stop before the next model call. The next process goes on with the queue (restore)."""
        self._stopping.set()
        if self._worker is not None:
            self._worker.join(timeout=SHUTDOWN_SECONDS)

    def _check(self, request: pb.StartRunRequest) -> None:
        if not _is_run_id(request.run_id):
            raise InvalidRunError("run_id must be lowercase words joined by hyphens")
        if request.theme not in self.themes:
            raise InvalidRunError(f"no theme {request.theme!r}")
        if request.style and request.style not in self.styles:
            raise InvalidRunError(f"no style {request.style!r}")
        if request.difficulty not in DIFFICULTIES:
            raise InvalidRunError(f"difficulty must be one of {sorted(DIFFICULTIES)}")
        if not 1 <= request.levels <= MAX_LEVELS:
            raise InvalidRunError(f"levels must be between 1 and {MAX_LEVELS}")

    def _check_still_known(self, run: pb.Run) -> None:
        """A saved run can be older than the themes."""
        if run.theme not in self.themes:
            raise InvalidRunError(f"the theme {run.theme} no longer exists")

    def _replace_gone_styles(self, run: pb.Run) -> None:
        """A renamed style mustn't block a daily run: it would hold up every day after it too."""
        for index, level in enumerate(run.levels, start=1):
            if level.status == pb.LEVEL_STATUS_PENDING and level.style not in self.styles:
                level.style = random_style(self.styles, level_seed(run.seed, index)).slug

    def _queued(self, run_id: str) -> pb.Run | None:
        for run, _ in self._queue:
            if run.run_id == run_id:
                return run
        return None

    def _enqueue(self, run: pb.Run, context: otel_context.Context) -> None:
        self._queue.append((run, context))
        if not self._working:
            self._working = True
            self._worker = threading.Thread(target=self._work_through_queue, name="runs")
            self._worker.start()

    def _give_up(self, run: pb.Run, error: str) -> None:
        _close(run, error)
        self._store.save_run(run.run_id, _to_json(run))

    def _load(self, run_id: str) -> pb.Run | None:
        saved = self._store.load_run(run_id)
        if saved is None:
            return None
        run = _from_json(saved)
        if run.status in (pb.RUN_STATUS_QUEUED, pb.RUN_STATUS_RUNNING):
            # It isn't in the queue, so the process that had it is gone.
            _close(run, "the pipeline was restarted")
        return run

    def _work_through_queue(self) -> None:
        while True:
            with self._changed:
                if self._stopping.is_set() or not self._queue:
                    self._working = False
                    return
                run, context = self._queue[0]
            self._work_on(run, context)

    def _work_on(self, run: pb.Run, context: otel_context.Context) -> None:
        token = otel_context.attach(context)
        error = ""
        interrupted = False
        with bound_contextvars(run_id=run.run_id):
            try:
                with self._change(run):
                    run.status = pb.RUN_STATUS_RUNNING
                self._build_levels(run, self.themes[run.theme])
            except RunStoppedError:
                interrupted = True
            except QuotaExhaustedError as stopped:
                log.warning("run.stopped_early", reason=str(stopped))
                error = str(stopped)
            except Exception as broken:
                log.exception("run.failed")
                error = f"{type(broken).__name__}: {broken}"

            # Saved before it is announced: whoever sees the end finds it in the bucket too.
            final = _copy(run)
            if interrupted:
                _put_back(final)
            else:
                _close(final, error)
            if not _can_continue(final):  # else a retry still needs the pictures, which cost money
                shutil.rmtree(self._work / run.run_id, ignore_errors=True)
            try:
                self._store.save_run(final.run_id, _to_json(final))
            except Exception:
                log.exception("run.not_saved")
            log.info("run.ended", status=pb.RunStatus.Name(final.status))
        with self._changed:
            run.CopyFrom(final)
            self._queue.popleft()
            self._changes += 1
            self._changed.notify_all()
        otel_context.detach(token)

    def _build_levels(self, run: pb.Run, theme: Theme) -> None:
        made_by = RunInfo(run.run_id, self._generator_name, self._git_sha)
        for index, level in enumerate(run.levels, start=1):
            if level.status != pb.LEVEL_STATUS_PENDING:
                continue  # an earlier attempt already dealt with it
            with self._change(run):
                level.status = pb.LEVEL_STATUS_RUNNING
            models = WatchedModels(
                self._generator,
                self._detector,
                before=self._stop_if_asked,
                answered=partial(self._note_call, run, level),
            )
            info = LevelInfo(level.name, theme.slug, run.difficulty, level_seed(run.seed, index))
            outcome = run_level(
                info,
                self._work / run.run_id / level.name,
                theme,
                self.styles[level.style],
                DIFFICULTIES[run.difficulty],
                models,
                models,
                made_by,
                paid=[call.cost_micros for call in level.calls if call.capability == "image"],
            )
            if isinstance(outcome, Built):
                self._store.save_level(run.run_id, level.name, outcome.bundle)
            with self._change(run):
                match outcome:
                    case Built():
                        level.status = pb.LEVEL_STATUS_BUILT
                    case Rejected(reasons=reasons):
                        level.status = pb.LEVEL_STATUS_REJECTED
                        level.error = "; ".join(f"{slug}: {why}" for slug, why in reasons.items())
                    case Failed(error=error):
                        level.status = pb.LEVEL_STATUS_FAILED
                        level.error = error

    def _stop_if_asked(self) -> None:
        if self._stopping.is_set():
            raise RunStoppedError("the pipeline was stopped")

    def _note_call(self, run: pb.Run, level: pb.Level, call: pb.ModelCall) -> None:
        with self._change(run):
            level.calls.append(call)

    @contextmanager
    def _change(self, run: pb.Run) -> Generator[None]:
        """Change the run while no one reads it, tell the watchers, then save it."""
        with self._changed:
            yield
            run.updated_at.GetCurrentTime()
            self._changes += 1
            self._changed.notify_all()
            snapshot = _copy(run)
        self._store.save_run(snapshot.run_id, _to_json(snapshot))


def _is_run_id(text: str) -> bool:
    return len(text) <= MAX_RUN_ID and RUN_ID.fullmatch(text) is not None


def _new_run(request: pb.StartRunRequest, styles: Mapping[str, Style]) -> pb.Run:
    run = pb.Run(
        run_id=request.run_id,
        status=pb.RUN_STATUS_QUEUED,
        theme=request.theme,
        difficulty=request.difficulty,
        seed=request.seed,
        style=request.style,
    )
    for index in range(1, request.levels + 1):
        # Named after the run: the name becomes the level's slug in the catalog, where a second
        # "market-d2-001" would replace the first.
        # The style is picked now and kept, so a change to the list can't change it halfway.
        run.levels.add(
            name=f"{request.run_id}-{index:03d}",
            status=pb.LEVEL_STATUS_PENDING,
            style=request.style or random_style(styles, level_seed(request.seed, index)).slug,
        )
    run.created_at.GetCurrentTime()
    return run


def _can_continue(run: pb.Run) -> bool:
    if run.status == pb.RUN_STATUS_SUCCEEDED:
        return False
    # A rejected level is a finished one. A failed one may have met a bad network: try it again.
    unfinished = (pb.LEVEL_STATUS_PENDING, pb.LEVEL_STATUS_FAILED)
    return any(level.status in unfinished for level in run.levels)


def _reopen(run: pb.Run) -> None:
    run.status = pb.RUN_STATUS_QUEUED
    run.error = ""
    for level in run.levels:
        if level.status == pb.LEVEL_STATUS_FAILED:
            level.status = pb.LEVEL_STATUS_PENDING
            level.error = ""


def _put_back(run: pb.Run) -> None:
    """Waiting again, and a level that was being built too."""
    for level in run.levels:
        if level.status == pb.LEVEL_STATUS_RUNNING:
            level.status = pb.LEVEL_STATUS_PENDING
    run.status = pb.RUN_STATUS_QUEUED
    run.updated_at.GetCurrentTime()


def _close(run: pb.Run, error: str) -> None:
    """Give the run its final status."""
    _put_back(run)
    built = any(level.status == pb.LEVEL_STATUS_BUILT for level in run.levels)
    run.status = pb.RUN_STATUS_SUCCEEDED if built and not error else pb.RUN_STATUS_FAILED
    run.error = error


def _copy(run: pb.Run) -> pb.Run:
    copy = pb.Run()
    copy.CopyFrom(run)
    return copy


def _from_json(saved: str) -> pb.Run:
    return json_format.Parse(saved, pb.Run(), ignore_unknown_fields=True)


def _to_json(run: pb.Run) -> str:
    return json_format.MessageToJson(run)


class PipelineServicer(pipeline_pb2_grpc.LevelPipelineServiceServicer):
    """Translates between gRPC and Runs. Nothing is decided here."""

    def __init__(self, runs: Runs) -> None:
        self._runs = runs

    def ListThemes(  # noqa: N802 (gRPC's names)
        self, request: pb.ListThemesRequest, context: grpc.ServicerContext
    ) -> pb.ListThemesResponse:
        return pb.ListThemesResponse(themes=sorted(self._runs.themes))

    def ListStyles(  # noqa: N802
        self, request: pb.ListStylesRequest, context: grpc.ServicerContext
    ) -> pb.ListStylesResponse:
        return pb.ListStylesResponse(styles=sorted(self._runs.styles))

    def StartRun(  # noqa: N802
        self, request: pb.StartRunRequest, context: grpc.ServicerContext
    ) -> pb.StartRunResponse:
        try:
            return pb.StartRunResponse(run=self._runs.start(request))
        except InvalidRunError as error:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, str(error))
        except QueueFullError as error:
            context.abort(grpc.StatusCode.RESOURCE_EXHAUSTED, str(error))

    def GetRun(  # noqa: N802
        self, request: pb.GetRunRequest, context: grpc.ServicerContext
    ) -> pb.GetRunResponse:
        try:
            return pb.GetRunResponse(run=self._runs.get(request.run_id))
        except UnknownRunError as error:
            context.abort(grpc.StatusCode.NOT_FOUND, str(error))

    def WatchRun(  # noqa: N802
        self, request: pb.WatchRunRequest, context: grpc.ServicerContext
    ) -> Iterator[pb.WatchRunResponse]:
        try:
            for run in self._runs.watch(request.run_id, context.is_active):
                yield pb.WatchRunResponse(run=run)
        except UnknownRunError as error:
            context.abort(grpc.StatusCode.NOT_FOUND, str(error))


def load_themes(folder: Path) -> dict[str, Theme]:
    """Every valid theme by its slug. A broken file costs that theme, not the service."""
    themes: dict[str, Theme] = {}
    for file in sorted(folder.glob("*.yaml")):
        try:
            theme = load_theme(file)
        except (ValidationError, yaml.YAMLError) as error:
            log.error("theme.invalid", file=file.name, error=str(error))
            continue
        themes[theme.slug] = theme
    return themes


def make_server(runs: Runs) -> grpc.Server:
    """The service plus gRPC's standard health check, which Kubernetes asks."""
    traced = server_interceptor(filter_=filters.negate(filters.health_check()))
    server = grpc.server(ThreadPoolExecutor(max_workers=WORKERS), interceptors=[traced])
    pipeline_pb2_grpc.add_LevelPipelineServiceServicer_to_server(PipelineServicer(runs), server)
    healthy = health.HealthServicer()
    healthy.set("", health_pb2.HealthCheckResponse.SERVING)
    health_pb2_grpc.add_HealthServicer_to_server(healthy, server)
    return server


def configure_tracing() -> TracerProvider | None:
    """Set up by OpenTelemetry's own OTEL_* variables. Without an endpoint, nothing is traced."""
    names = ("OTEL_EXPORTER_OTLP_ENDPOINT", "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT")
    if not any(os.environ.get(name) for name in names):
        return None
    provider = TracerProvider()
    provider.add_span_processor(BatchSpanProcessor(OTLPSpanExporter()))
    trace.set_tracer_provider(provider)
    HTTPXClientInstrumentor().instrument()
    return provider


app = typer.Typer(help="Serve the pipeline over gRPC.")


@app.command()
def serve(
    openrouter_key: Annotated[str, typer.Option(envvar="OPENROUTER_API_KEY", show_default=False)],
    r2_access_key_id: Annotated[str, typer.Option(envvar="R2_ACCESS_KEY_ID", show_default=False)],
    r2_secret_access_key: Annotated[
        str, typer.Option(envvar="R2_SECRET_ACCESS_KEY", show_default=False)
    ],
    cloudflare_account: Annotated[
        str, typer.Option(envvar="CLOUDFLARE_ACCOUNT_ID", show_default=False)
    ],
    cloudflare_token: Annotated[
        str, typer.Option(envvar="CLOUDFLARE_API_TOKEN", show_default=False)
    ] = "",
    drafts_bucket: Annotated[str, typer.Option(envvar="R2_DRAFTS_BUCKET")] = "hidden-object-drafts",
    models: Annotated[Path, typer.Option(envvar="LEVELGEN_MODELS")] = Path("models.yaml"),
    allow_paid: Annotated[bool, typer.Option(envvar="LEVELGEN_ALLOW_PAID")] = False,
    themes: Path = Path("themes"),
    styles: Path = Path("styles.yaml"),
    work: Annotated[Path, typer.Option(help="Scratch space: losing it is fine.")] = Path("work"),
    git_sha: Annotated[str, typer.Option(envvar="GIT_SHA")] = "",
    port: int = 9090,
) -> None:
    """Serve until SIGTERM. No TLS and no login: the network policy decides who may call."""
    configure_logging()
    tracing = configure_tracing()
    with ExitStack() as clients:
        try:
            generator, detector = open_models(
                load_models(models),
                Keys(openrouter_key, cloudflare_account, cloudflare_token),
                clients,
                allow_paid=allow_paid,
            )
            all_styles = load_styles(styles)
        except (OSError, ValueError) as error:
            raise typer.BadParameter(str(error)) from error
        runs = Runs(
            R2DraftStore(
                r2_client(cloudflare_account, r2_access_key_id, r2_secret_access_key),
                drafts_bucket,
            ),
            load_themes(themes),
            all_styles,
            generator,
            detector,
            work,
            generator_name=f"levelgen {version('levelgen')}",
            git_sha=git_sha or None,
        )
        try:
            runs.restore()
        except Exception:  # new runs still work without the old ones
            log.exception("queue.not_restored")
        server = make_server(runs)
        server.add_insecure_port(f"[::]:{port}")
        server.start()
        log.info("server.started", port=port, themes=sorted(runs.themes))

        asked_to_stop = threading.Event()
        signal.signal(signal.SIGTERM, lambda *_: asked_to_stop.set())
        signal.signal(signal.SIGINT, lambda *_: asked_to_stop.set())
        while not asked_to_stop.wait(timeout=1):  # Windows only notices Ctrl+C between waits
            pass
        server.stop(grace=1)
        runs.stop()
    if tracing is not None:
        tracing.shutdown()  # sends the spans that are still waiting


def main() -> None:
    app()
