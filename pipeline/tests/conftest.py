from pathlib import Path

import pytest

from levelgen.theme import Theme, load_theme

PIPELINE = Path(__file__).resolve().parents[1]
CONTRACTS = PIPELINE.parent / "contracts" / "level-bundle" / "v1"


@pytest.fixture
def theme() -> Theme:
    """The real market theme, asking for 6 objects and keeping 4, so tests stay small."""
    real = load_theme(PIPELINE / "themes" / "market.yaml")
    return real.model_copy(update={"objects_per_level": 4, "objects_to_request": 6})