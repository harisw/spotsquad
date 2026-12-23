"""A theme: the scene prompt and the pool of objects its levels ask for."""

import random
from pathlib import Path
from typing import Self

import yaml
from pydantic import BaseModel, ConfigDict, Field, model_validator

from levelgen.contract import Extent, Fraction, Shape, Slug
from levelgen.domain.difficulty import DIFFICULTIES, Difficulty

# How big to draw an object next to the theme's landmark: image models can compare two things, but
# they can't measure a percentage. Each says less than was meant, because models draw bigger.
# (up to this share of the landmark, what the prompt says)
SIZES_IN_WORDS = (
    (0.30, "about a fifth as long as"),
    (0.55, "about a third as long as"),
    (0.80, "about half as long as"),
    (float("inf"), "about two thirds as long as"),
)


class ThemeModel(BaseModel):
    model_config = ConfigDict(frozen=True, extra="forbid")


class ObjectSpec(ThemeModel):
    slug: Slug
    label: str = Field(min_length=1, max_length=100)  # what gets drawn and looked for
    name: str = Field(min_length=1, max_length=200)  # what players read, in English
    size: Extent  # long side to ask for at scale 1.0, in the unit difficulty.py describes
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
    """What makes a detected object a fair answer. The sides are limits at scale 1.0."""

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

    def scaled(self, scale: float) -> Rules:
        """The limits move with the objects, so every difficulty is judged equally strictly."""
        return self.model_copy(
            update={"min_side": self.min_side * scale, "max_side": self.max_side * scale}
        )


class Theme(ThemeModel):
    slug: Slug
    scene_prompt: str = Field(min_length=1)  # uses {objects}, {style} and {landmark_size}
    aspect_ratio: str = Field(default="3:2", pattern=r"^\d+:\d+$")
    landmark: str = Field(min_length=1)  # a familiar thing in the scene, to size the objects by
    landmark_size: Extent  # its size at scale 1.0: sets the camera distance
    rules: Rules = Rules()
    objects: list[ObjectSpec]

    @model_validator(mode="after")
    def _consistent(self) -> Self:
        slugs = [o.slug for o in self.objects]
        labels = [label_key(o.label) for o in self.objects]
        if len(set(slugs)) != len(slugs) or len(set(labels)) != len(labels):
            raise ValueError("object slugs and labels must be unique within a theme")
        most = max(d.candidates for d in DIFFICULTIES.values())
        if len(self.objects) < most:
            raise ValueError(f"need at least {most} objects, for the hardest difficulty")
        for o in self.objects:
            # Asking for a size the rules then reject would waste a paid drawing.
            if not self.rules.min_side <= o.size <= self.rules.max_side:
                raise ValueError(f"{o.slug}: size {o.size} is outside min_side..max_side")
        return self

    def request(self, seed: int, difficulty: Difficulty) -> list[ObjectSpec]:
        """The objects one level asks the image model for. Same seed, same objects."""
        return random.Random(seed).sample(self.objects, difficulty.candidates)

    def scene_text(self, requested: list[ObjectSpec], scale: float, look: str) -> str:
        return self.scene_prompt.format(
            objects=self._listing(requested),
            style=look,
            landmark_size=f"{self.landmark_size * scale:.0%}",
        )

    def _listing(self, requested: list[ObjectSpec]) -> str:
        """The objects grouped by size. No scale: they shrink with the landmark."""
        groups: dict[str, list[str]] = {words: [] for _, words in SIZES_IN_WORDS}
        for spec in requested:
            groups[self._size_in_words(spec)].append(f"- {spec.label}")
        paragraphs = []
        for words, lines in groups.items():
            if lines:
                heading = f"Each {words} the {self.landmark}:"
                paragraphs.append("\n".join([heading, *lines]))
        return "\n".join(paragraphs)

    def _size_in_words(self, spec: ObjectSpec) -> str:
        share = spec.size / self.landmark_size
        for limit, words in SIZES_IN_WORDS:
            if share <= limit:
                return words
        raise AssertionError("unreachable: the last limit is infinite")


def label_key(label: str) -> str:
    """Models echo labels back with different case and spacing: compare them like this."""
    return " ".join(label.lower().split())


# The only disk read in domain/: a one-line loader isn't worth a module of its own in application/.
def load_theme(path: Path) -> Theme:
    return Theme.model_validate(yaml.safe_load(path.read_text(encoding="utf-8")))
