"""What a detector saw: labelled boxes. Pure code: no network, no image decoding.

The prompt and the parser live together because they are two halves of one format.
"""

import json
from collections.abc import Sequence
from dataclasses import dataclass
from enum import StrEnum

from levelgen.theme import Area, label_key


@dataclass(frozen=True, slots=True)
class Box:
    """A rectangle in fractions of the image: (0, 0) is the top-left corner, 1 the full side."""

    left: float
    top: float
    right: float
    bottom: float

    def __post_init__(self) -> None:
        if not (0 <= self.left < self.right <= 1 and 0 <= self.top < self.bottom <= 1):
            raise ValueError(f"not a box inside the image: {self}")

    @property
    def width(self) -> float:
        return self.right - self.left

    @property
    def height(self) -> float:
        return self.bottom - self.top

    def iou(self, other: Box) -> float:
        """Intersection over union: 1 for the same box, 0 for boxes that don't touch."""
        w = min(self.right, other.right) - max(self.left, other.left)
        h = min(self.bottom, other.bottom) - max(self.top, other.top)
        if w <= 0 or h <= 0:
            return 0.0
        overlap = w * h
        return overlap / (self.width * self.height + other.width * other.height - overlap)

    def near(self, other: Box, gap_x: float, gap_y: float) -> bool:
        """True when the boxes overlap or are closer than the gap."""
        return (
            self.left - gap_x < other.right
            and other.left < self.right + gap_x
            and self.top - gap_y < other.bottom
            and other.top < self.bottom + gap_y
        )

    def inside(self, area: Area) -> bool:
        return (
            area.left <= self.left
            and self.right <= area.right
            and area.top <= self.top
            and self.bottom <= area.bottom
        )


@dataclass(frozen=True, slots=True)
class Detection:
    label: str  # normalized with label_key
    box: Box


class BoxFormat(StrEnum):
    """How a model writes a box. Ask in the format the model was trained on: it is more accurate."""

    XYXY_1000 = "xyxy-1000"  # [x_min, y_min, x_max, y_max], 0-1000 (Qwen3-VL and most others)
    YXYX_1000 = "yxyx-1000"  # [y_min, x_min, y_max, x_max], 0-1000 (Gemini and Gemma)


def detection_prompt(labels: Sequence[str], box_format: BoxFormat) -> str:
    order = (
        "x_min, y_min, x_max, y_max"
        if box_format is BoxFormat.XYXY_1000
        else "y_min, x_min, y_max, x_max"
    )
    listing = "\n".join(f"- {label}" for label in labels)
    return (
        "Find every instance of these objects in the image:\n"
        f"{listing}\n\n"
        "Count carefully: if an object appears twice, return both. "
        "Leave out objects you cannot see.\n"
        'Answer with JSON only: a list of {"label": <a name from the list>, '
        f'"box": [{order}]}}, with coordinates normalized to 0-1000.'
    )


BOX_KEYS = ("box", "box_2d", "bbox")


class DetectionParseError(ValueError):
    """The reply holds no JSON list at all. A single bad box is skipped instead."""


def parse_detections(text: str, box_format: BoxFormat) -> list[Detection]:
    """Read a detector's reply. Models wrap JSON in prose and code fences: take the outer [...]."""
    start, end = text.find("["), text.rfind("]")
    if start == -1 or end < start:
        raise DetectionParseError(f"no JSON list in the reply: {text[:200]!r}")
    try:
        items = json.loads(text[start : end + 1])
    except json.JSONDecodeError as error:
        raise DetectionParseError(f"the reply's list is not valid JSON: {error}") from error
    if not isinstance(items, list):
        raise DetectionParseError("the reply's JSON is not a list")
    found = [d for item in items if (d := _detection(item, box_format)) is not None]
    if items and not found:
        # Every item was unreadable: that's a format we don't understand, not "saw nothing".
        raise DetectionParseError(f"none of the {len(items)} items has a label and a box")
    return found


def _detection(item: object, box_format: BoxFormat) -> Detection | None:
    """One {"label", "box"} item, or None when it is malformed. The raw reply is kept on disk."""
    if not isinstance(item, dict):
        return None
    # Models trained on Gemini-style output write "box_2d" whatever the prompt asked for.
    label, numbers = item.get("label"), next((item[k] for k in BOX_KEYS if k in item), None)
    if not isinstance(label, str) or not isinstance(numbers, list) or len(numbers) != 4:
        return None
    # bool is a subclass of int in Python: without the second check, true would read as 1.
    if not all(isinstance(n, int | float) and not isinstance(n, bool) for n in numbers):
        return None
    if box_format is BoxFormat.YXYX_1000:
        numbers = [numbers[1], numbers[0], numbers[3], numbers[2]]
    x1, y1, x2, y2 = (min(max(float(n), 0.0), 1000.0) / 1000 for n in numbers)
    left, right, top, bottom = min(x1, x2), max(x1, x2), min(y1, y2), max(y1, y2)
    if left == right or top == bottom:
        return None
    return Detection(label_key(label), Box(left, top, right, bottom))
