"""Writing, previewing and approving a bundle: the only files that leave the pipeline."""

import io
import math
import shutil
from collections.abc import Sequence
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path

from PIL import Image, ImageDraw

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

BUNDLE_FILES = ("scene.png", "manifest.json", "answer.json")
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
) -> tuple[Manifest, Answer]:
    folder.mkdir(parents=True, exist_ok=True)
    buffer = io.BytesIO()
    scene.save(buffer, format="PNG")  # providers may send JPEG or WebP; the contract says PNG
    scene_png = buffer.getvalue()
    answer = Answer(
        level=info.level,
        placements=[
            Placement(slug=p.spec.slug, region=to_region(p.box, p.spec.shape)) for p in picks
        ],
    )
    manifest = Manifest(
        level=info.level,
        theme=info.theme,
        image=SceneImage(width=scene.width, height=scene.height, sha256=sha256_of(scene_png)),
        objects=[
            HiddenObject(slug=p.spec.slug, prompt_label=p.spec.label, names={"en": p.spec.name})
            for p in picks
        ],
        provenance=Provenance(
            run_id=run.run_id,
            generator=run.generator,
            git_sha=run.git_sha,
            created_at=datetime.now(UTC),
            seed=info.seed,
            total_cost_micros=sum(s.cost_micros for s in steps),
            steps=steps,
        ),
    )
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
    return read_bundle(folder)  # what we wrote must pass the same checks as what we import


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


def approve(bundle: Path, approved_root: Path) -> Path:
    """Check the bundle, then copy the three importable files. The preview stays behind."""
    manifest, _ = read_bundle(bundle)
    target = approved_root / manifest.level
    if target.exists():
        shutil.rmtree(target)
    target.mkdir(parents=True)
    for name in BUNDLE_FILES:
        shutil.copy2(bundle / name, target / name)
    return target
