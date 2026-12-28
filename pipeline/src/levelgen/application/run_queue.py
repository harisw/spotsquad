"""The service's queue of runs: a background thread makes them one at a time.

One at a time, because the models' rate limits leave nothing to win with two.
"""

import threading
from collections import deque
from collections.abc import Callable, Generator, Iterator, Mapping
from contextlib import contextmanager

from opentelemetry import context as otel_context
from opentelemetry import trace
from structlog.contextvars import bound_contextvars

from levelgen.application.ports import DraftStore, QuotaExhaustedError, RunStoppedError
from levelgen.application.run_builder import RunBuilder
from levelgen.application.run_state import (
    InvalidRunError,
    bring_up_to_date,
    can_continue,
    check_request,
    copy_run,
    is_run_id,
    load_run,
    mark_finished,
    mark_queued,
    new_run,
    reopen,
    save_run,
    saved_runs,
)
from levelgen.domain.style import Style
from levelgen.domain.theme import Theme
from levelgen.log import log
from levelgen.pb import pipeline_pb2 as pb

MAX_RUNS = 10  # in the queue, with the one being made
SHUTDOWN_SECONDS = 25  # Kubernetes kills the pod after 30


class QueueFullError(RuntimeError):
    """MAX_RUNS runs are waiting or running."""


class UnknownRunError(LookupError):
    """No run has this id."""


class RunQueue:
    """Queues and watches runs. The drafts bucket remembers them, also the waiting ones."""

    def __init__(
        self,
        store: DraftStore,
        themes: Mapping[str, Theme],
        styles: Mapping[str, Style],
        builder: RunBuilder,
    ) -> None:
        self.themes = themes
        self.styles = styles
        self._store = store
        self._builder = builder
        # Guards the fields below and the queued runs themselves. Notified on every change.
        self._lock = threading.Condition()
        # The first one is being made. Each with the trace of whoever asked for it.
        self._queue: deque[tuple[pb.Run, otel_context.Context]] = deque()
        self._working = False
        self._version = 0  # goes up with every change, so a watcher knows when to look
        self._worker: threading.Thread | None = None
        self._stopping = threading.Event()

    def start(self, request: pb.StartRunRequest) -> pb.Run:
        check_request(request, self.themes, self.styles)
        with self._lock:
            queued = self._find_queued(request.run_id)
            if queued is not None:
                return copy_run(queued)
            run = self._load(request.run_id)
            if run is None:
                run = new_run(request, self.styles)
            elif not can_continue(run):
                return run
            else:
                reopen(run)
            bring_up_to_date(run, self.themes, self.styles)
            if len(self._queue) >= MAX_RUNS:
                raise QueueFullError(f"{MAX_RUNS} runs are waiting or running")

            span = trace.get_current_span().get_span_context()
            run.trace_id = trace.format_trace_id(span.trace_id) if span.is_valid else ""
            run.updated_at.GetCurrentTime()
            save_run(self._store, run)
            # The run takes the StartRun span along, so the whole run is one trace.
            self._enqueue(run, otel_context.get_current())
            return copy_run(run)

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
                bring_up_to_date(run, self.themes, self.styles)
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
                return copy_run(queued)
        run = self._load(run_id) if is_run_id(run_id) else None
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
                snapshot = copy_run(run)
            yield snapshot
            if snapshot.status in (pb.RUN_STATUS_SUCCEEDED, pb.RUN_STATUS_FAILED):
                return

    def stop(self) -> None:
        """Stop before the next model call. The next process goes on with the queue (restore)."""
        self._stopping.set()
        if self._worker is not None:
            self._worker.join(timeout=SHUTDOWN_SECONDS)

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
        mark_finished(run, error)
        save_run(self._store, run)

    def _load(self, run_id: str) -> pb.Run | None:
        run = load_run(self._store, run_id)
        if run is not None and run.status in (pb.RUN_STATUS_QUEUED, pb.RUN_STATUS_RUNNING):
            # It isn't in the queue, so the process that had it is gone.
            mark_finished(run, "the pipeline was restarted")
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
                self._builder.build(run, self._update_run, self._stop_if_asked)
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
        final = copy_run(run)
        if interrupted:
            mark_queued(final)
        else:
            mark_finished(final, error)
        if not can_continue(final):  # else a retry still needs the pictures, which cost money
            self._builder.delete_work(run.run_id)
        try:
            save_run(self._store, final)
        except Exception:
            log.exception("run.not_saved")
        log.info("run.ended", status=pb.RunStatus.Name(final.status))
        with self._lock:
            run.CopyFrom(final)
            self._queue.popleft()
            self._version += 1
            self._lock.notify_all()

    def _stop_if_asked(self) -> None:
        if self._stopping.is_set():
            raise RunStoppedError("the pipeline was stopped")

    @contextmanager
    def _update_run(self, run: pb.Run) -> Generator[None]:
        """Change the run while no one reads it, tell the watchers, then save it."""
        with self._lock:
            yield
            run.updated_at.GetCurrentTime()
            self._version += 1
            self._lock.notify_all()
            snapshot = copy_run(run)
        save_run(self._store, snapshot)
