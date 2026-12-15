"""Boxes in fractions of the image, and the measures the selection rules use."""

from dataclasses import dataclass

from levelgen.domain.theme import Area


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
