"""A style: how a scene is drawn, whatever its theme."""

import random
from collections.abc import Mapping
from pathlib import Path

import yaml
from pydantic import BaseModel, ConfigDict, Field, TypeAdapter

from levelgen.contract import Slug


class Style(BaseModel):
    model_config = ConfigDict(frozen=True, extra="forbid")

    slug: Slug
    look: str = Field(min_length=1, max_length=300)  # goes into the scene prompt


def random_style(styles: Mapping[str, Style], seed: int) -> Style:
    """Same seed, same style, whatever the order of the list."""
    return styles[random.Random(f"style:{seed}").choice(sorted(styles))]


# Here for the same reason as load_theme.
def load_styles(path: Path) -> dict[str, Style]:
    """Every style by its slug."""
    entries = TypeAdapter(list[Style]).validate_python(
        yaml.safe_load(path.read_text(encoding="utf-8"))
    )
    styles = {style.slug: style for style in entries}
    if not styles or len(styles) != len(entries):
        raise ValueError(f"{path.name} needs at least one style, and every slug only once")
    return styles
