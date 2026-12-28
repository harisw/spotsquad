"""Writing, previewing and approving a bundle: the only files that leave the pipeline."""

import io
import math
from collections.abc import Sequence
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path

from PIL import Image, ImageDraw

from levelgen.application.ports import BundleStore
from levelgen.contract import (
    Answer,
    HiddenObject,
    Manifest,
    Placement,
    Provenance,
    Region,
    SceneImage,
    Shape,
    Step,
    read_bundle,
    sha256_of,
)
from levelgen.domain.geometry import Box
from levelgen.domain.selection import Pick

UNITS = 10_000  # regions are stored to 4 decimals, like the hand-measured seed


@dataclass(frozen=True, slots=True)
class RunInfo:
    run_id: str
    generator: str  # e.g. "levelgen 0.1.0"
    git_sha: str | None


@dataclass(frozen=True, slots=True)
class LevelInfo:
    level: str
    theme: str
    difficulty: int
    seed: int


def to_region(box: Box, shape: Shape) -> Region:
    """Round outwards to whole units, so the region still covers the whole object."""
    left, top = math.floor(box.left * UNITS), math.floor(box.top * UNITS)
    right, bottom = math.ceil(box.right * UNITS), math.ceil(box.bottom * UNITS)
    return Region(
        shape=shape,
        x=left / UNITS,
        y=top / UNITS,
        w=(right - left) / UNITS,
        h=(bottom - top) / UNITS,
    )


def write_bundle(
    folder: Path,
    info: LevelInfo,
    scene: Image.Image,
    picks: Sequence[Pick],
    steps: list[Step],
    run: RunInfo,
) -> None:
    folder.mkdir(parents=True, exist_ok=True)
    buffer = io.BytesIO()
    scene.save(buffer, format="PNG")  # providers may send JPEG or WebP; the contract says PNG
    scene_png = buffer.getvalue()
    answer = Answer(
        level=info.level,
        placements=[
            Placement(slug=pick.spec.slug, region=to_region(pick.box, pick.spec.shape))
            for pick in picks
        ],
    )
    manifest = _build_manifest(info, scene, scene_png, picks, steps, run)
    (folder / "scene.png").write_bytes(scene_png)
    (folder / "answer.json").write_text(
        answer.model_dump_json(by_alias=True, indent=2), encoding="utf-8"
    )
    preview(scene, answer).save(folder / "preview.png")
    # manifest.json goes last: the runner treats a bundle with a manifest as finished, so it
    # must not exist until everything else does. Same rule as a step's record.
    (folder / "manifest.json").write_text(
        manifest.model_dump_json(by_alias=True, indent=2), encoding="utf-8"
    )
    read_bundle(folder)  # what we wrote must pass the same checks as what we import


def _build_manifest(
    info: LevelInfo,
    scene: Image.Image,
    scene_png: bytes,
    picks: Sequence[Pick],
    steps: list[Step],
    run: RunInfo,
) -> Manifest:
    return Manifest(
        level=info.level,
        theme=info.theme,
        difficulty=info.difficulty,
        image=SceneImage(width=scene.width, height=scene.height, sha256=sha256_of(scene_png)),
        objects=[
            HiddenObject(
                slug=pick.spec.slug, prompt_label=pick.spec.label, names={"en": pick.spec.name}
            )
            for pick in picks
        ],
        provenance=Provenance(
            run_id=run.run_id,
            generator=run.generator,
            git_sha=run.git_sha,
            created_at=datetime.now(UTC),
            seed=info.seed,
            total_cost_micros=sum(step.cost_micros for step in steps),
            steps=steps,
        ),
    )


def preview(scene: Image.Image, answer: Answer) -> Image.Image:
    """The scene with every answer outlined and named: what a reviewer looks at."""
    image = scene.convert("RGB")
    draw = ImageDraw.Draw(image)
    for placement in answer.placements:
        r = placement.region
        corners = (
            r.x * image.width,
            r.y * image.height,
            (r.x + r.w) * image.width,
            (r.y + r.h) * image.height,
        )
        if r.shape is Shape.ELLIPSE:
            draw.ellipse(corners, outline=(230, 0, 0), width=3)
        else:
            draw.rectangle(corners, outline=(230, 0, 0), width=3)
        draw.text((corners[0], max(0, corners[1] - 14)), placement.slug, fill=(230, 0, 0))
    return image


def approve(bundle: Path, store: BundleStore) -> str:
    """Check the bundle against the contract, then publish it. The preview stays local."""
    manifest, _ = read_bundle(bundle)
    return store.publish(manifest.level, bundle)
