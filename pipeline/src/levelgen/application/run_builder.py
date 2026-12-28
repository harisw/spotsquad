"""Makes the levels of one run, and keeps what comes out in the drafts bucket."""

import shutil
import time
from collections.abc import Callable, Mapping, Sequence
from contextlib import AbstractContextManager
from functools import partial
from pathlib import Path

from levelgen.application.bundle import LevelInfo, RunInfo
from levelgen.application.level import Built, LevelOutcome, Rejected
from levelgen.application.ports import Detector, DraftStore, ImageGenerator, Reply
from levelgen.application.run_state import record_outcome
from levelgen.application.runner import Failed, level_seed, run_level
from levelgen.domain.difficulty import DIFFICULTIES
from levelgen.domain.style import Style
from levelgen.domain.theme import Theme
from levelgen.pb import pipeline_pb2 as pb

# Opens a `with` block in which the run may be changed. The queue then saves and announces it.
type UpdateRun = Callable[[pb.Run], AbstractContextManager[None]]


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


class RunBuilder:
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
        self._store = store
        self._themes = themes
        self._styles = styles
        self._generator = generator
        self._detector = detector
        self._work = work
        self._generator_name = generator_name
        self._git_sha = git_sha

    def build(self, run: pb.Run, update_run: UpdateRun, stop_if_asked: Callable[[], None]) -> None:
        """Build the levels that are pending. Every change to the run goes through `update_run`."""
        theme = self._themes[run.theme]
        for index, level in enumerate(run.levels, start=1):
            if level.status != pb.LEVEL_STATUS_PENDING:
                continue  # an earlier attempt already dealt with it
            with update_run(run):
                level.status = pb.LEVEL_STATUS_RUNNING
            models = WatchedModels(
                self._generator,
                self._detector,
                before=stop_if_asked,
                answered=partial(_note_call, run, level, update_run),
            )
            outcome = self._build_level(run, level, theme, level_seed(run.seed, index), models)
            match outcome:
                case Built(bundle=bundle):
                    self._store.save_level(run.run_id, level.name, bundle)
                case Rejected(pictures=pictures):
                    self._store.save_rejected(run.run_id, level.name, pictures)
            with update_run(run):
                record_outcome(level, outcome)

    def _build_level(
        self, run: pb.Run, level: pb.Level, theme: Theme, seed: int, models: WatchedModels
    ) -> LevelOutcome | Failed:
        return run_level(
            LevelInfo(level.name, theme.slug, run.difficulty, seed),
            self._work / run.run_id / level.name,
            theme,
            self._styles[level.style],
            DIFFICULTIES[run.difficulty],
            models,
            models,
            RunInfo(run.run_id, self._generator_name, self._git_sha),
            paid=[call.cost_micros for call in level.calls if call.capability == "image"],
        )

    def delete_work(self, run_id: str) -> None:
        shutil.rmtree(self._work / run_id, ignore_errors=True)


def _note_call(run: pb.Run, level: pb.Level, update_run: UpdateRun, call: pb.ModelCall) -> None:
    with update_run(run):
        level.calls.append(call)
