"""The service's queue of runs: a background thread makes them one at a time.

One at a time, because the models' rate limits leave nothing to win with two.
"""

import re
import shutil
import threading
import time
from collections import deque
from collections.abc import Callable, Generator, Iterator, Mapping, Sequence
from contextlib import contextmanager
from functools import partial
from pathlib import Path

from google.protobuf import json_format
from opentelemetry import context as otel_context
from opentelemetry import trace
from structlog.contextvars import bound_contextvars

from levelgen.application.bundle import LevelInfo, RunInfo
from levelgen.application.level import Built, LevelOutcome, Rejected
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
from levelgen.domain.style import Style, random_style
from levelgen.domain.theme import Theme
from levelgen.log import log
from levelgen.pb import pipeline_pb2 as pb

# Part of folder names and of level slugs, so nothing else may get in (no "../").
RUN_ID = re.compile(r"[a-z0-9]+(-[a-z0-9]+)*")
MAX_RUN_ID = 80
MAX_LEVELS = 10
MAX_RUNS = 10  # in the queue, with the one being made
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
        self._lock = threading.Condition()
        # The first one is being made. Each with the trace of whoever asked for it.
        self._queue: deque[tuple[pb.Run, otel_context.Context]] = deque()
        self._working = False
        self._version = 0  # goes up with every change, so a watcher knows when to look
        self._worker: threading.Thread | None = None
        self._stopping = threading.Event()

    def start(self, request: pb.StartRunRequest) -> pb.Run:
        self._validate_request(request)
        with self._lock:
            queued = self._find_queued(request.run_id)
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
        for run in saved_runs(self._store):
            if run.status == pb.RUN_STATUS_QUEUED:
                waiting.append(run)
            elif run.status == pb.RUN_STATUS_RUNNING:
                # A process that stops in order puts its run back. This one crashed, and the run may
                # be why: whoever wants it again has to ask, or it could crash and cost forever.
                self._mark_failed(run, "the pipeline was restarted")
        waiting.sort(key=lambda run: run.created_at.ToNanoseconds())
        for run in waiting:
            try:
                self._check_still_known(run)
                self._replace_gone_styles(run)
            except InvalidRunError as error:
                self._mark_failed(run, str(error))
                continue
            with self._lock:
                self._enqueue(run, otel_context.get_current())
        log.info("queue.restored", runs=len(waiting))

    def get(self, run_id: str) -> pb.Run:
        with self._lock:
            queued = self._find_queued(run_id)
            if queued is not None:
                return _copy(queued)
        run = self._load(run_id) if _is_run_id(run_id) else None
        if run is None:
            raise UnknownRunError(f"no run {run_id}")
        return run

    def watch(self, run_id: str, still_wanted: Callable[[], bool]) -> Iterator[pb.Run]:
        """The current state, then each change, until the run ends or nobody listens any more."""
        with self._lock:
            run = self._find_queued(run_id)
        if run is None:
            yield self.get(run_id)
            return
        seen_version = -1
        while still_wanted():
            with self._lock:
                if self._version == seen_version:
                    self._lock.wait(timeout=1)  # then look whether it's still wanted
                if self._version == seen_version:
                    continue
                seen_version = self._version
                snapshot = _copy(run)
            yield snapshot
            if snapshot.status in (pb.RUN_STATUS_SUCCEEDED, pb.RUN_STATUS_FAILED):
                return

    def stop(self) -> None:
        """Stop before the next model call. The next process goes on with the queue (restore)."""
        self._stopping.set()
        if self._worker is not None:
            self._worker.join(timeout=SHUTDOWN_SECONDS)

    def _validate_request(self, request: pb.StartRunRequest) -> None:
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

    def _find_queued(self, run_id: str) -> pb.Run | None:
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

    def _mark_failed(self, run: pb.Run, error: str) -> None:
        _mark_finished(run, error)
        self._store.save_run(run.run_id, _to_json(run))

    def _load(self, run_id: str) -> pb.Run | None:
        saved = self._store.load_run(run_id)
        if saved is None:
            return None
        run = _from_json(saved)
        if run.status in (pb.RUN_STATUS_QUEUED, pb.RUN_STATUS_RUNNING):
            # It isn't in the queue, so the process that had it is gone.
            _mark_finished(run, "the pipeline was restarted")
        return run

    def _work_through_queue(self) -> None:
        while True:
            with self._lock:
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
                with self._update_run(run):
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
            self._finish_run(run, error, interrupted)
        otel_context.detach(token)

    def _finish_run(self, run: pb.Run, error: str, interrupted: bool) -> None:
        # Saved before it is announced: whoever sees the end finds it in the bucket too.
        final = _copy(run)
        if interrupted:
            _mark_queued(final)
        else:
            _mark_finished(final, error)
        if not _can_continue(final):  # else a retry still needs the pictures, which cost money
            shutil.rmtree(self._work / run.run_id, ignore_errors=True)
        try:
            self._store.save_run(final.run_id, _to_json(final))
        except Exception:
            log.exception("run.not_saved")
        log.info("run.ended", status=pb.RunStatus.Name(final.status))
        with self._lock:
            run.CopyFrom(final)
            self._queue.popleft()
            self._version += 1
            self._lock.notify_all()

    def _build_levels(self, run: pb.Run, theme: Theme) -> None:
        for index, level in enumerate(run.levels, start=1):
            if level.status != pb.LEVEL_STATUS_PENDING:
                continue  # an earlier attempt already dealt with it
            with self._update_run(run):
                level.status = pb.LEVEL_STATUS_RUNNING
            outcome = self._build_one_level(run, level, theme, level_seed(run.seed, index))
            match outcome:
                case Built(bundle=bundle):
                    self._store.save_level(run.run_id, level.name, bundle)
                case Rejected(pictures=pictures):
                    self._store.save_rejected(run.run_id, level.name, pictures)
            with self._update_run(run):
                _record_outcome(level, outcome)

    def _build_one_level(
        self, run: pb.Run, level: pb.Level, theme: Theme, seed: int
    ) -> LevelOutcome | Failed:
        models = WatchedModels(
            self._generator,
            self._detector,
            before=self._stop_if_asked,
            answered=partial(self._note_call, run, level),
        )
        return run_level(
            LevelInfo(level.name, theme.slug, run.difficulty, seed),
            self._work / run.run_id / level.name,
            theme,
            self.styles[level.style],
            DIFFICULTIES[run.difficulty],
            models,
            models,
            RunInfo(run.run_id, self._generator_name, self._git_sha),
            paid=[call.cost_micros for call in level.calls if call.capability == "image"],
        )

    def _stop_if_asked(self) -> None:
        if self._stopping.is_set():
            raise RunStoppedError("the pipeline was stopped")

    def _note_call(self, run: pb.Run, level: pb.Level, call: pb.ModelCall) -> None:
        with self._update_run(run):
            level.calls.append(call)

    @contextmanager
    def _update_run(self, run: pb.Run) -> Generator[None]:
        """Change the run while no one reads it, tell the watchers, then save it."""
        with self._lock:
            yield
            run.updated_at.GetCurrentTime()
            self._version += 1
            self._lock.notify_all()
            snapshot = _copy(run)
        self._store.save_run(snapshot.run_id, _to_json(snapshot))


def saved_runs(store: DraftStore) -> list[pb.Run]:
    """Every run in the bucket. One that can't be read is logged and left out."""
    runs: list[pb.Run] = []
    for run_id in store.run_ids():
        saved = store.load_run(run_id)
        if saved is None:
            continue
        try:
            runs.append(_from_json(saved))
        except json_format.ParseError:
            log.exception("run.unreadable", run_id=run_id)
    return runs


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


def _record_outcome(level: pb.Level, outcome: LevelOutcome | Failed) -> None:
    match outcome:
        case Built():
            level.status = pb.LEVEL_STATUS_BUILT
        case Rejected(reasons=reasons):
            level.status = pb.LEVEL_STATUS_REJECTED
            level.error = "; ".join(f"{slug}: {why}" for slug, why in reasons.items())
        case Failed(error=error):
            level.status = pb.LEVEL_STATUS_FAILED
            level.error = error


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


def _mark_queued(run: pb.Run) -> None:
    """Waiting again, and a level that was being built too."""
    for level in run.levels:
        if level.status == pb.LEVEL_STATUS_RUNNING:
            level.status = pb.LEVEL_STATUS_PENDING
    run.status = pb.RUN_STATUS_QUEUED
    run.updated_at.GetCurrentTime()


def _mark_finished(run: pb.Run, error: str) -> None:
    """Give the run its final status."""
    _mark_queued(run)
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
