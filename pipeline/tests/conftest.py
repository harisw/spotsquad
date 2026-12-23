import io
import json
from collections.abc import Sequence
from pathlib import Path

import pytest
import structlog
from PIL import Image

from levelgen.application.ports import Reply
from levelgen.domain.detection import BoxFormat
from levelgen.domain.difficulty import Difficulty
from levelgen.domain.style import Style
from levelgen.domain.theme import ObjectSpec, Theme, load_theme

PIPELINE = Path(__file__).resolve().parents[1]
CONTRACTS = PIPELINE.parent / "contracts" / "level-bundle" / "v1"
# Asks for 6 objects and keeps 4, so tests stay small and don't depend on the real table.
SMALL = Difficulty(number=2, to_find=4, candidates=6, scale=1.0)
INK = Style(slug="ink", look="Black ink on white paper.")


@pytest.fixture(autouse=True)
def _fresh_logging() -> None:
    """The command line points the log at the stream it was given, which a test soon closes."""
    structlog.reset_defaults()


@pytest.fixture
def theme() -> Theme:
    return load_theme(PIPELINE / "themes" / "market.yaml")


class FakeGenerator:
    """Draws a plain image of the size it was told. Counts calls, so tests can check the cache."""

    def __init__(self, width: int = 600, height: int = 400, cost_micros: int = 0) -> None:
        self.size = (width, height)
        self.cost_micros = cost_micros
        self.prompts: list[str] = []

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        self.prompts.append(prompt)
        buffer = io.BytesIO()
        Image.new("RGB", self.size, (200, 180, 140)).save(buffer, format="PNG")
        request_id = f"img-{len(self.prompts)}"
        return Reply(buffer.getvalue(), "fake", "fake-image", prompt, request_id, self.cost_micros)


class FakeDetector:
    """Says it sees whatever the test laid out: a list of (label, [x1, y1, x2, y2]) per call."""

    def __init__(self, *replies: list[tuple[str, list[int]]]) -> None:
        self.replies = list(replies)  # one list of (label, box) per call; the last one repeats
        self.calls = 0

    def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
        found = self.replies[min(self.calls, len(self.replies) - 1)]
        self.calls += 1
        text = "```json\n" + json.dumps([{"label": lb, "box": box} for lb, box in found]) + "\n```"
        return seen(text, f"det-{self.calls}")

    def require_available(self) -> None:
        pass


def seen(text: str, request_id: str | None = None) -> Reply:
    """A detector's reply, with boxes as [x1, y1, x2, y2]."""
    return Reply(
        text.encode(),
        "fake",
        "fake-vision",
        "find things",
        request_id,
        box_format=BoxFormat.XYXY_1000,
    )


def spread_out(objects: list[ObjectSpec]) -> list[tuple[str, list[int]]]:
    """One well-sized box per object, in a row across the play area, far apart."""
    return [(o.label, [60 + i * 150, 600, 140 + i * 150, 700]) for i, o in enumerate(objects)]
