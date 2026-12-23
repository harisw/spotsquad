"""Boxes in fractions of the image, and the measures the selection rules use."""

from dataclasses import dataclass

from levelgen.domain.theme import Area

# How much to show around an object when zooming in: enough to still see it when its box was off.
ZOOM_OUT = 2.5  # times the box's long side
MIN_ZOOM_SIDE = 0.32  # of the image's short side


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

    def surroundings(self, width: int, height: int) -> Box:
        """A square of whole pixels around this box, moved where needed to stay in the image."""
        short = min(width, height)
        long_side = max(self.width * width, self.height * height)
        side = round(min(short, max(MIN_ZOOM_SIDE * short, ZOOM_OUT * long_side)))
        middle_x = (self.left + self.right) / 2 * width
        middle_y = (self.top + self.bottom) / 2 * height
        left = min(max(round(middle_x - side / 2), 0), width - side)
        top = min(max(round(middle_y - side / 2), 0), height - side)
        return Box(left / width, top / height, (left + side) / width, (top + side) / height)

    def placed_in(self, frame: Box) -> Box:
        """This box was measured inside `frame`: the same place, measured in the whole image."""
        return Box(
            frame.left + self.left * frame.width,
            frame.top + self.top * frame.height,
            min(1.0, frame.left + self.right * frame.width),  # rounding can pass 1 by a hair
            min(1.0, frame.top + self.bottom * frame.height),
        )

    def inside(self, area: Area) -> bool:
        return (
            area.left <= self.left
            and self.right <= area.right
            and area.top <= self.top
            and self.bottom <= area.bottom
        )
