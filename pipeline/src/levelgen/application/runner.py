"""A run: several levels, built one after another, each in its own folder. Running again resumes.

Levels are built in sequence on purpose. OpenRouter's free tier allows about one request every three
seconds, so running levels in parallel would only make them wait for each other. Each level is
independent, though: scaling out later means one process per level, not a rewrite.
"""

import hashlib
from collections.abc import Mapping, Sequence
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path

from opentelemetry.trace import Status, StatusCode
from pydantic import BaseModel, ConfigDict
from structlog.contextvars import bound_contextvars

from levelgen.application.budget import CappedGenerator
from levelgen.application.bundle import LevelInfo, RunInfo
from levelgen.application.level import Built, LevelOutcome, Rejected, build_level
from levelgen.application.ports import (
    Detector,
    ImageGenerator,
    QuotaExhaustedError,
    RunStoppedError,
)
from levelgen.domain.difficulty import Difficulty
from levelgen.domain.style import Style, random_style
from levelgen.domain.theme import Theme
from levelgen.log import log
from levelgen.tracing import tracer


class RunSettings(BaseModel):
    """Everything a run was started with, saved as run.json so a resume uses the same values."""

    # ignore: a run.json from before models.yaml also names its models, which no longer matter.
    model_config = ConfigDict(frozen=True, extra="ignore")

    run_id: str
    theme_file: Path
    difficulty: int  # a row of DIFFICULTIES
    levels: int
    seed: int
    style: str | None = None  # None: a random one for each level
    allow_paid: bool
    git_sha: str | None
    started_at: datetime


@dataclass(slots=True)
class RunReport:
    built: list[str] = field(default_factory=list)
    skipped: list[str] = field(default_factory=list)  # already built by an earlier attempt
    rejected: dict[str, Mapping[str, str]] = field(default_factory=dict)
    failed: list[str] = field(default_factory=list)
    stopped_early: bool = False


@dataclass(frozen=True, slots=True)
class Failed:
    """The level broke on an error nobody expected. The log has its traceback."""

    error: str


def level_seed(run_seed: int, index: int) -> int:
    """A stable seed per level: level 3 gets the same objects whether or not 1 and 2 ran."""
    return int.from_bytes(hashlib.sha256(f"{run_seed}:{index}".encode()).digest()[:8])


def run_level(
    info: LevelInfo,
    folder: Path,
    theme: Theme,
    style: Style,
    difficulty: Difficulty,
    generator: ImageGenerator,
    detector: Detector,
    run: RunInfo,
    paid: Sequence[int] = (),
) -> LevelOutcome | Failed:
    """Build one level. Only what stops the whole run is raised.

    `paid` is what each picture of an earlier try cost, so a retry doesn't get a new budget.
    """
    capped = CappedGenerator(generator, paid)
    with (
        bound_contextvars(level_slug=info.level),
        tracer.start_as_current_span(
            f"level {info.level}", attributes={"style": style.slug}
        ) as span,
    ):
        try:
            outcome = build_level(info, folder, theme, style, difficulty, capped, detector, run)
        except QuotaExhaustedError, RunStoppedError:
            raise
        except Exception as error:
            # One broken level must not cost the others: log it with its traceback.
            log.exception("level.failed")
            reason = f"{type(error).__name__}: {error}"
            span.set_status(Status(StatusCode.ERROR, reason))  # caught here, so the span can't tell
            return Failed(reason)
        match outcome:
            case Built(attempts=attempts):
                log.info("level.built", attempts=attempts, style=style.slug)
            case Rejected(reasons=reasons):
                log.warning("level.rejected", reasons=reasons)
        return outcome


def run_levels(
    settings: RunSettings,
    theme: Theme,
    styles: Mapping[str, Style],
    difficulty: Difficulty,
    generator: ImageGenerator,
    detector: Detector,
    folder: Path,
    generator_name: str,
) -> RunReport:
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "run.json").write_text(settings.model_dump_json(indent=2), encoding="utf-8")
    run = RunInfo(run_id=settings.run_id, generator=generator_name, git_sha=settings.git_sha)
    report = RunReport()

    with bound_contextvars(run_id=settings.run_id):
        for index in range(1, settings.levels + 1):
            info = LevelInfo(
                level=f"{theme.slug}-d{difficulty.number}-{index:03d}",
                theme=theme.slug,
                difficulty=difficulty.number,
                seed=level_seed(settings.seed, index),
            )
            style = styles[settings.style] if settings.style else random_style(styles, info.seed)
            level_folder = folder / info.level
            if (level_folder / "bundle" / "manifest.json").exists():
                report.skipped.append(info.level)
                continue
            try:
                outcome = run_level(
                    info, level_folder, theme, style, difficulty, generator, detector, run
                )
            except QuotaExhaustedError:
                log.error("run.quota_exhausted", built=len(report.built))
                report.stopped_early = True
                break
            match outcome:
                case Built():
                    report.built.append(info.level)
                case Rejected(reasons=reasons):
                    report.rejected[info.level] = reasons
                case Failed():
                    report.failed.append(info.level)
    return report
