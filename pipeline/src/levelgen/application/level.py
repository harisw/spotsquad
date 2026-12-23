"""Building one level: draw a scene, look at it, pick the answers, write the bundle."""

import json
from collections.abc import Mapping
from dataclasses import asdict, dataclass
from functools import partial
from pathlib import Path

from levelgen.application.budget import LevelBudgetError
from levelgen.application.bundle import LevelInfo, RunInfo, write_bundle
from levelgen.application.looking import SceneLook
from levelgen.application.ports import Detector, ImageGenerator, Reply
from levelgen.application.steps import STEP_VERSION, StepStore, fingerprint
from levelgen.contract import Step
from levelgen.domain.difficulty import Difficulty
from levelgen.domain.selection import Selection, disputed_objects, select_answers
from levelgen.domain.style import Style
from levelgen.domain.theme import Theme
from levelgen.log import log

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
        look = SceneLook(store, detector, scene_png, attempt)
        select = partial(
            select_answers,
            requested,
            rules=rules,
            wanted=difficulty.to_find,
            width=look.scene.width,
            height=look.scene.height,
            seed=info.seed,
        )
        passes = look.whole([o.label for o in requested])
        selection = select(passes)
        if len(selection.picks) < difficulty.to_find:
            # Much cheaper than another picture, and often enough.
            passes = look.closer(passes, disputed_objects(requested, passes, rules.min_iou))
            selection = select(passes)
        steps.extend(look.steps)
        _save_selection(folder / f"a{attempt}-selection.json", selection)
        log.info("level.selected", attempt=attempt, picked=len(selection.picks))
        if len(selection.picks) == difficulty.to_find:
            write_bundle(folder / "bundle", info, look.scene, selection.picks, steps, run)
            return Built(folder / "bundle", attempt)

    return Rejected(MAX_ATTEMPTS, selection.rejected)


def _save_selection(path: Path, selection: Selection) -> None:
    """Why each object was kept or dropped: the first file to open when a level looks wrong."""
    summary = {
        "picked": {p.spec.slug: asdict(p.box) for p in selection.picks},
        "rejected": selection.rejected,
    }
    path.write_text(json.dumps(summary, indent=2), encoding="utf-8")
