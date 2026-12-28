"""A run: what a valid one is, how its status changes, and how it is saved. No threads."""

import re
from collections.abc import Mapping

from google.protobuf import json_format

from levelgen.application.level import Built, LevelOutcome, Rejected
from levelgen.application.ports import DraftStore
from levelgen.application.runner import Failed, level_seed
from levelgen.domain.difficulty import DIFFICULTIES
from levelgen.domain.style import Style, random_style
from levelgen.domain.theme import Theme
from levelgen.log import log
from levelgen.pb import pipeline_pb2 as pb

# Part of folder names and of level slugs, so nothing else may get in (no "../").
RUN_ID = re.compile(r"[a-z0-9]+(-[a-z0-9]+)*")
MAX_RUN_ID = 80
MAX_LEVELS = 10


class InvalidRunError(ValueError):
    """The request can't be a run."""


def is_run_id(text: str) -> bool:
    return len(text) <= MAX_RUN_ID and RUN_ID.fullmatch(text) is not None


def check_request(
    request: pb.StartRunRequest, themes: Mapping[str, Theme], styles: Mapping[str, Style]
) -> None:
    if not is_run_id(request.run_id):
        raise InvalidRunError("run_id must be lowercase words joined by hyphens")
    if request.theme not in themes:
        raise InvalidRunError(f"no theme {request.theme!r}")
    if request.style and request.style not in styles:
        raise InvalidRunError(f"no style {request.style!r}")
    if request.difficulty not in DIFFICULTIES:
        raise InvalidRunError(f"difficulty must be one of {sorted(DIFFICULTIES)}")
    if not 1 <= request.levels <= MAX_LEVELS:
        raise InvalidRunError(f"levels must be between 1 and {MAX_LEVELS}")


def bring_up_to_date(run: pb.Run, themes: Mapping[str, Theme], styles: Mapping[str, Style]) -> None:
    """A saved run can be older than the themes and styles."""
    if run.theme not in themes:
        raise InvalidRunError(f"the theme {run.theme} no longer exists")
    # A renamed style mustn't block a daily run: it would hold up every day after it too.
    for index, level in enumerate(run.levels, start=1):
        if level.status == pb.LEVEL_STATUS_PENDING and level.style not in styles:
            level.style = random_style(styles, level_seed(run.seed, index)).slug


def new_run(request: pb.StartRunRequest, styles: Mapping[str, Style]) -> pb.Run:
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


def record_outcome(level: pb.Level, outcome: LevelOutcome | Failed) -> None:
    match outcome:
        case Built():
            level.status = pb.LEVEL_STATUS_BUILT
        case Rejected(reasons=reasons):
            level.status = pb.LEVEL_STATUS_REJECTED
            level.error = "; ".join(f"{slug}: {why}" for slug, why in reasons.items())
        case Failed(error=error):
            level.status = pb.LEVEL_STATUS_FAILED
            level.error = error


def can_continue(run: pb.Run) -> bool:
    if run.status == pb.RUN_STATUS_SUCCEEDED:
        return False
    # A rejected level is a finished one. A failed one may have met a bad network: try it again.
    unfinished = (pb.LEVEL_STATUS_PENDING, pb.LEVEL_STATUS_FAILED)
    return any(level.status in unfinished for level in run.levels)


def reopen(run: pb.Run) -> None:
    run.status = pb.RUN_STATUS_QUEUED
    run.error = ""
    for level in run.levels:
        if level.status == pb.LEVEL_STATUS_FAILED:
            level.status = pb.LEVEL_STATUS_PENDING
            level.error = ""


def mark_queued(run: pb.Run) -> None:
    """Waiting again, and a level that was being built too."""
    for level in run.levels:
        if level.status == pb.LEVEL_STATUS_RUNNING:
            level.status = pb.LEVEL_STATUS_PENDING
    run.status = pb.RUN_STATUS_QUEUED
    run.updated_at.GetCurrentTime()


def mark_finished(run: pb.Run, error: str) -> None:
    """Give the run its final status."""
    mark_queued(run)
    built = any(level.status == pb.LEVEL_STATUS_BUILT for level in run.levels)
    run.status = pb.RUN_STATUS_SUCCEEDED if built and not error else pb.RUN_STATUS_FAILED
    run.error = error


def copy_run(run: pb.Run) -> pb.Run:
    copy = pb.Run()
    copy.CopyFrom(run)
    return copy


def save_run(store: DraftStore, run: pb.Run) -> None:
    store.save_run(run.run_id, json_format.MessageToJson(run))


def load_run(store: DraftStore, run_id: str) -> pb.Run | None:
    saved = store.load_run(run_id)
    if saved is None:
        return None
    return json_format.Parse(saved, pb.Run(), ignore_unknown_fields=True)


def saved_runs(store: DraftStore) -> list[pb.Run]:
    """Every run in the bucket. One that can't be read is logged and left out."""
    runs: list[pb.Run] = []
    for run_id in store.run_ids():
        try:
            run = load_run(store, run_id)
        except json_format.ParseError:
            log.exception("run.unreadable", run_id=run_id)
            continue
        if run is not None:
            runs.append(run)
    return runs
