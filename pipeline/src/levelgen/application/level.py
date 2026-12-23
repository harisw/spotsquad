"""Building one level: draw a scene, look at it twice, pick the answers, write the bundle."""

import io
import json
from collections.abc import Mapping
from dataclasses import asdict, dataclass
from functools import partial
from pathlib import Path

from PIL import Image

from levelgen.application.budget import LevelBudgetError
from levelgen.application.bundle import LevelInfo, RunInfo, write_bundle
from levelgen.application.ports import Detector, ImageGenerator, Reply
from levelgen.application.steps import StepStore, fingerprint
from levelgen.contract import Step, sha256_of
from levelgen.domain.detection import (
    Detection,
    DetectionParseError,
    parse_detections,
)
from levelgen.domain.difficulty import Difficulty
from levelgen.domain.selection import Selection, select_answers
from levelgen.domain.style import Style
from levelgen.domain.theme import Theme
from levelgen.log import log

STEP_VERSION = 2  # bump when a step's code changes what it makes: old cache entries go stale
DETECTION_PASSES = 2
MAX_ATTEMPTS = 2


@dataclass(frozen=True, slots=True)
class Built:
    bundle: Path
    attempts: int


@dataclass(frozen=True, slots=True)
class Rejected:
    """Too few fair answers in every attempt the level could afford.

    Expected sometimes: a result, not an exception.
    """

    attempts: int
    reasons: Mapping[str, str]


type LevelOutcome = Built | Rejected


# Each step's file name says which slot it fills (attempt 2, detection pass 1); its fingerprint
# says what went into it. A slot whose inputs changed is made again; an unchanged one is reused,
# whichever model made it: which one answers depends on the day's quotas, so it is not an input.
def build_level(
    info: LevelInfo,
    folder: Path,
    theme: Theme,
    style: Style,
    difficulty: Difficulty,
    generator: ImageGenerator,
    detector: Detector,
    run: RunInfo,
) -> LevelOutcome:
    store = StepStore(folder / "steps")
    requested = theme.request(info.seed, difficulty)
    scene_prompt = theme.scene_text(requested, difficulty.scale, style.look)
    rules = theme.rules.scaled(difficulty.scale)
    steps: list[Step] = []
    selection = Selection(picks=())

    def draw() -> Reply:
        detector.require_available()  # a picture nobody can check is money wasted
        return generator.generate(scene_prompt, theme.aspect_ratio)

    for attempt in range(1, MAX_ATTEMPTS + 1):
        try:
            scene_png, record = store.run(
                f"a{attempt}-scene.png",
                key=fingerprint(
                    step="scene",
                    version=STEP_VERSION,
                    prompt=scene_prompt,
                    aspect_ratio=theme.aspect_ratio,
                    level=info.level,
                ),
                attempt=attempt,
                call=draw,
            )
        except LevelBudgetError as error:
            return Rejected(attempt - 1, {**selection.rejected, "budget": str(error)})
        steps.append(record.as_step())
        scene = Image.open(io.BytesIO(scene_png))
        scene.load()

        passes, records = _detect(store, detector, scene_png, [o.label for o in requested], attempt)
        steps.extend(records)
        selection = select_answers(
            requested,
            passes,
            rules=rules,
            wanted=difficulty.to_find,
            width=scene.width,
            height=scene.height,
            seed=info.seed,
        )
        _save_selection(folder / f"a{attempt}-selection.json", selection)
        log.info("level.selected", attempt=attempt, picked=len(selection.picks))
        if len(selection.picks) == difficulty.to_find:
            write_bundle(folder / "bundle", info, scene, selection.picks, steps, run)
            return Built(folder / "bundle", attempt)

    return Rejected(MAX_ATTEMPTS, selection.rejected)


def _detect(
    store: StepStore,
    detector: Detector,
    scene_png: bytes,
    labels: list[str],
    attempt: int,
) -> tuple[list[list[Detection]], list[Step]]:
    """Ask the detector DETECTION_PASSES times. Returns what each pass saw, and the step records."""
    passes: list[list[Detection]] = []
    records: list[Step] = []
    for number in range(1, DETECTION_PASSES + 1):
        text, record = store.run(
            f"a{attempt}-detect-{number}.txt",
            key=fingerprint(
                step="detect",
                version=STEP_VERSION,
                labels="\n".join(labels),
                scene=sha256_of(scene_png),
            ),
            attempt=attempt,
            call=partial(detector.detect, scene_png, labels),
        )
        records.append(record.as_step())
        if record.box_format is None:
            raise ValueError(f"{record.model} didn't say how it writes a box")
        try:
            passes.append(parse_detections(text.decode("utf-8"), record.box_format))
        except DetectionParseError as error:
            # Counts as "saw nothing": this attempt fails its checks and the next one redraws.
            log.warning("detect.unreadable", pass_number=number, error=str(error))
            passes.append([])
    return passes, records


def _save_selection(path: Path, selection: Selection) -> None:
    """Why each object was kept or dropped: the first file to open when a level looks wrong."""
    summary = {
        "picked": {p.spec.slug: asdict(p.box) for p in selection.picks},
        "rejected": selection.rejected,
    }
    path.write_text(json.dumps(summary, indent=2), encoding="utf-8")
