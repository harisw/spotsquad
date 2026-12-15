"""Level bundle schema v1: the contract between this pipeline and the Spring importer.

A bundle is a folder with three files:
- scene.png      the finished picture
- manifest.json  what the level contains and how it was made (safe to show)
- answer.json    where each object is (the answer key: never served to players)
"""

import hashlib
import io
from datetime import datetime
from enum import StrEnum
from pathlib import Path
from typing import Annotated, Any, Literal, Self

from PIL import Image
from pydantic import BaseModel, ConfigDict, Field, StringConstraints, model_validator
from pydantic.alias_generators import to_camel

Slug = Annotated[str, StringConstraints(pattern=r"^[a-z0-9]+(?:-[a-z0-9]+)*$", max_length=100)]
Locale = Annotated[str, StringConstraints(pattern=r"^[a-z]{2}(?:-[A-Z]{2})?$")]
Sha256 = Annotated[str, StringConstraints(pattern=r"^[0-9a-f]{64}$")]
Fraction = Annotated[float, Field(ge=0, le=1)]
Extent = Annotated[float, Field(gt=0, le=1)]
Micros = Annotated[int, Field(ge=0, description="US dollars x 1,000,000")]


class ContractModel(BaseModel):
    """camelCase on the wire (Jackson's default), snake_case in Python, immutable, strict."""

    model_config = ConfigDict(
        frozen=True, extra="forbid", alias_generator=to_camel, populate_by_name=True
    )


class Shape(StrEnum):
    RECT = "RECT"
    ELLIPSE = "ELLIPSE"


class Region(ContractModel):
    """A shape in normalized coordinates: (0, 0) is the top-left corner, 1 the full width."""

    shape: Shape
    x: Fraction
    y: Fraction
    w: Extent
    h: Extent

    @model_validator(mode="after")
    def _inside_image(self) -> Self:
        if self.x + self.w > 1 or self.y + self.h > 1:
            raise ValueError("region must lie inside the image: x + w <= 1 and y + h <= 1")
        return self


class Placement(ContractModel):
    slug: Slug
    region: Region


class Answer(ContractModel):
    schema_version: Literal[1] = 1
    level: Slug
    placements: list[Placement] = Field(min_length=1)

    @model_validator(mode="after")
    def _one_placement_per_object(self) -> Self:
        slugs = [p.slug for p in self.placements]
        if len(slugs) != len(set(slugs)):
            raise ValueError("each object may appear only once in a level")
        return self


class SceneImage(ContractModel):
    file: Literal["scene.png"] = "scene.png"
    width: int = Field(gt=0)
    height: int = Field(gt=0)
    sha256: Sha256


class HiddenObject(ContractModel):
    slug: Slug
    prompt_label: str = Field(min_length=1, max_length=200)
    names: dict[Locale, Annotated[str, StringConstraints(min_length=1, max_length=200)]]

    @model_validator(mode="after")
    def _has_english(self) -> Self:
        if "en" not in self.names:
            raise ValueError("every object needs an English name")
        return self


class Step(ContractModel):
    """How one artifact was made. Generative calls can't be replayed: this record is the history."""

    name: str
    provider: str
    model: str
    prompt: str | None
    attempt: int = Field(ge=1)
    fingerprint: Sha256
    cost_micros: Micros
    duration_ms: int = Field(ge=0)
    request_id: str | None


class Provenance(ContractModel):
    run_id: str
    generator: str
    git_sha: str | None
    created_at: datetime
    seed: int
    total_cost_micros: Micros
    steps: list[Step]


class Manifest(ContractModel):
    schema_version: Literal[1] = 1
    level: Slug
    theme: Slug
    # Optional, so bundles made before difficulties existed stay valid v1 bundles.
    difficulty: int = Field(default=2, ge=1, description="1 is the easiest")
    image: SceneImage
    objects: list[HiddenObject] = Field(min_length=1)
    provenance: Provenance


class BundleError(ValueError):
    """The two files are each valid but don't describe the same level."""


def check_consistent(manifest: Manifest, answer: Answer) -> None:
    """Rules that span two files, which a JSON Schema can't express."""
    if manifest.level != answer.level:
        raise BundleError(f"manifest is for {manifest.level!r}, answer is for {answer.level!r}")
    listed = {o.slug for o in manifest.objects}
    placed = {p.slug for p in answer.placements}
    if listed != placed:
        raise BundleError(
            f"objects without a placement: {sorted(listed - placed)}, "
            f"placements without an object: {sorted(placed - listed)}"
        )


def sha256_of(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def read_bundle(folder: Path) -> tuple[Manifest, Answer]:
    """Parse and check a bundle: each file on its own, then the rules that span files."""
    manifest = Manifest.model_validate_json((folder / "manifest.json").read_text(encoding="utf-8"))
    answer = Answer.model_validate_json((folder / "answer.json").read_text(encoding="utf-8"))
    check_consistent(manifest, answer)
    scene_png = (folder / "scene.png").read_bytes()
    if sha256_of(scene_png) != manifest.image.sha256:
        raise BundleError("scene.png does not match the checksum in manifest.json")
    with Image.open(io.BytesIO(scene_png)) as scene:
        if scene.size != (manifest.image.width, manifest.image.height):
            raise BundleError(
                f"scene.png is {scene.size}, manifest.json says "
                f"{(manifest.image.width, manifest.image.height)}"
            )
    return manifest, answer


def json_schemas() -> dict[str, dict[str, Any]]:
    """The published contract: written to contracts/level-bundle/v1, guarded by a snapshot test."""
    return {
        "manifest": Manifest.model_json_schema(by_alias=True),
        "answer": Answer.model_json_schema(by_alias=True),
    }
