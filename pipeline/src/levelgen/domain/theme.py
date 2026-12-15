"""A theme: the art style, the scene prompt and the pool of objects its levels ask for."""

import random
from pathlib import Path
from typing import Self

import yaml
from pydantic import BaseModel, ConfigDict, Field, model_validator

from levelgen.contract import Extent, Fraction, Shape, Slug


class ThemeModel(BaseModel):
    model_config = ConfigDict(frozen=True, extra="forbid")


class ObjectSpec(ThemeModel):
    slug: Slug
    label: str = Field(min_length=1, max_length=100)  # what gets drawn and looked for
    name: str = Field(min_length=1, max_length=200)  # what players read, in English
    shape: Shape = Shape.RECT  # ELLIPSE for round things: a ring that hugs them reads better


class Area(ThemeModel):
    """Where answers may be, as fractions of the image. Keeps guitars out of the sky."""

    left: Fraction = 0.0
    top: Fraction = 0.0
    right: Fraction = 1.0
    bottom: Fraction = 1.0

    @model_validator(mode="after")
    def _not_empty(self) -> Self:
        if self.left >= self.right or self.top >= self.bottom:
            raise ValueError("area must have left < right and top < bottom")
        return self


class Rules(ThemeModel):
    """What makes a detected object a fair answer. Sizes are fractions of the image's short side."""

    area: Area = Area()
    min_side: Extent = 0.03  # the object's short side: big enough to click
    max_side: Extent = 0.15  # the object's long side: small enough to be a search
    gap: Fraction = 0.01  # space between two answers, so one click can't hit both
    min_iou: Extent = 0.5  # how much the detection passes must agree on where an object is

    @model_validator(mode="after")
    def _sizes_ordered(self) -> Self:
        if self.min_side > self.max_side:
            raise ValueError("min_side must not exceed max_side")
        return self


class Theme(ThemeModel):
    slug: Slug
    style: str = Field(min_length=1)
    scene_prompt: str = Field(min_length=1)  # uses {objects} and {style}
    aspect_ratio: str = Field(default="3:2", pattern=r"^\d+:\d+$")
    objects_per_level: int = Field(default=8, ge=1)
    candidates_per_level: int = Field(default=12, ge=1)  # more than we need: some won't make it
    rules: Rules = Rules()
    objects: list[ObjectSpec]

    @model_validator(mode="after")
    def _consistent(self) -> Self:
        slugs = [o.slug for o in self.objects]
        labels = [label_key(o.label) for o in self.objects]
        if len(set(slugs)) != len(slugs) or len(set(labels)) != len(labels):
            raise ValueError("object slugs and labels must be unique within a theme")
        if not self.objects_per_level <= self.candidates_per_level <= len(self.objects):
            raise ValueError("need objects_per_level <= candidates_per_level <= number of objects")
        return self

    def request(self, seed: int) -> list[ObjectSpec]:
        """The objects one level asks the image model for. Same seed, same objects."""
        return random.Random(seed).sample(self.objects, self.candidates_per_level)

    def scene_text(self, requested: list[ObjectSpec]) -> str:
        listing = "\n".join(f"- {o.label}" for o in requested)
        return self.scene_prompt.format(objects=listing, style=self.style)


def label_key(label: str) -> str:
    """Models echo labels back with different case and spacing: compare them like this."""
    return " ".join(label.lower().split())


# The only disk read in domain/: a one-line loader isn't worth a module of its own in application/.
def load_theme(path: Path) -> Theme:
    return Theme.model_validate(yaml.safe_load(path.read_text(encoding="utf-8")))
