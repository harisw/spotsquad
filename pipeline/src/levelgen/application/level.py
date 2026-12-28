"""Building one level: draw a scene, look at it, pick the answers, write the bundle."""

import json
from collections.abc import Mapping
from dataclasses import asdict, dataclass
from pathlib import Path

from levelgen.application.budget import LevelBudgetError
from levelgen.application.bundle import LevelInfo, RunInfo, write_bundle
from levelgen.application.ports import Detector, ImageGenerator, Reply
from levelgen.application.scene_inspector import SceneInspector
from levelgen.application.steps import STEP_VERSION, StepStore, fingerprint
from levelgen.contract import Step
from levelgen.domain.detection import Detection
from levelgen.domain.difficulty import Difficulty
from levelgen.domain.selection import Selection, disputed_objects, select_answers
from levelgen.domain.style import Style
from levelgen.domain.theme import ObjectSpec, Rules, Theme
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

    pictures: tuple[Path, ...]  # one per attempt
    reasons: Mapping[str, str]

    @property
    def attempts(self) -> int:
        return len(self.pictures)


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
    pictures: list[Path] = []
    selection = Selection(picks=())

    for attempt in range(1, MAX_ATTEMPTS + 1):
        try:
            scene_png, scene_step = _draw_scene(
                store, generator, detector, scene_prompt, theme.aspect_ratio, info.level, attempt
            )
        except LevelBudgetError as error:
            return Rejected(tuple(pictures), {**selection.rejected, "budget": str(error)})
        pictures.append(folder / "steps" / scene_step.name)
        inspector = SceneInspector(store, detector, scene_png, attempt)
        selection = _find_answers(inspector, requested, rules, difficulty.to_find, info.seed)
        steps += [scene_step, *inspector.steps]
        _save_selection(folder / f"a{attempt}-selection.json", selection)
        log.info("level.selected", attempt=attempt, picked=len(selection.picks))
        if len(selection.picks) == difficulty.to_find:
            write_bundle(folder / "bundle", info, inspector.scene, selection.picks, steps, run)
            return Built(folder / "bundle", attempt)

    return Rejected(tuple(pictures), selection.rejected)


def _draw_scene(
    store: StepStore,
    generator: ImageGenerator,
    detector: Detector,
    prompt: str,
    aspect_ratio: str,
    level: str,
    attempt: int,
) -> tuple[bytes, Step]:
    def draw() -> Reply:
        detector.require_available()  # a picture nobody can check is money wasted
        return generator.generate(prompt, aspect_ratio)

    scene_png, record = store.run(
        f"a{attempt}-scene.png",
        key=fingerprint(
            step="scene",
            version=STEP_VERSION,
            prompt=prompt,
            aspect_ratio=aspect_ratio,
            level=level,
        ),
        attempt=attempt,
        call=draw,
    )
    return scene_png, record.as_step()


def _find_answers(
    inspector: SceneInspector, requested: list[ObjectSpec], rules: Rules, wanted: int, seed: int
) -> Selection:
    def select(passes: list[list[Detection]]) -> Selection:
        width, height = inspector.scene.size
        return select_answers(
            requested, passes, rules=rules, wanted=wanted, width=width, height=height, seed=seed
        )

    passes = inspector.detect_all([spec.label for spec in requested])
    selection = select(passes)
    if len(selection.picks) == wanted:
        return selection
    
    disputed = disputed_objects(requested, passes, rules.min_iou)
    return select(inspector.recheck_disputed(passes, disputed))


def _save_selection(path: Path, selection: Selection) -> None:
    """Why each object was kept or dropped: the first file to open when a level looks wrong."""
    summary = {
        "picked": {pick.spec.slug: asdict(pick.box) for pick in selection.picks},
        "rejected": selection.rejected,
    }
    path.write_text(json.dumps(summary, indent=2), encoding="utf-8")
