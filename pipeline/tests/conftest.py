import io
import json
from pathlib import Path

import pytest
from PIL import Image

from levelgen.application.ports import Reply
from levelgen.domain.detection import BoxFormat
from levelgen.domain.theme import ObjectSpec, Theme, load_theme

PIPELINE = Path(__file__).resolve().parents[1]
CONTRACTS = PIPELINE.parent / "contracts" / "level-bundle" / "v1"


@pytest.fixture
def theme() -> Theme:
    """The real market theme, asking for 6 objects and keeping 4, so tests stay small."""
    real = load_theme(PIPELINE / "themes" / "market.yaml")
    return real.model_copy(update={"objects_per_level": 4, "candidates_per_level": 6})


class FakeGenerator:
    """Draws a plain image of the size it was told. Counts calls, so tests can check the cache."""

    provider = "fake"
    model = "fake-image"

    def __init__(self, width: int = 600, height: int = 400) -> None:
        self.size = (width, height)
        self.prompts: list[str] = []

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        self.prompts.append(prompt)
        buffer = io.BytesIO()
        Image.new("RGB", self.size, (200, 180, 140)).save(buffer, format="PNG")
        return Reply(buffer.getvalue(), self.model, f"img-{len(self.prompts)}")


class FakeDetector:
    """Says it sees whatever the test laid out: a list of (label, [x1, y1, x2, y2]) per call."""

    provider = "fake"
    model = "fake-vision"
    box_format = BoxFormat.XYXY_1000

    def __init__(self, *replies: list[tuple[str, list[int]]]) -> None:
        self.replies = list(replies)  # one list of (label, box) per call; the last one repeats
        self.calls = 0

    def detect(self, png: bytes, prompt: str) -> Reply:
        found = self.replies[min(self.calls, len(self.replies) - 1)]
        self.calls += 1
        text = "```json\n" + json.dumps([{"label": lb, "box": box} for lb, box in found]) + "\n```"
        return Reply(text.encode(), self.model, f"det-{self.calls}")


def spread_out(objects: list[ObjectSpec]) -> list[tuple[str, list[int]]]:
    """One well-sized box per object, in a row across the play area, far apart."""
    return [(o.label, [60 + i * 150, 600, 140 + i * 150, 700]) for i, o in enumerate(objects)]
