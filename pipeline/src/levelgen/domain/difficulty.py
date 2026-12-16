"""How hard a level is. One row per difficulty: to add or tune one, edit the table below.

Every size in this project uses one unit: a fraction of the image's short side. Themes give sizes
at scale 1.0, and a difficulty multiplies them all: the objects, the limits that judge them and
the scenery around them. So a new difficulty needs no change to any theme.
"""

from dataclasses import dataclass


@dataclass(frozen=True, slots=True)
class Difficulty:
    number: int
    to_find: int  # how many objects players look for
    candidates: int  # how many to draw: more than we need, because some won't be fair answers
    scale: float  # 1.0 draws the theme's own sizes; smaller is harder


DIFFICULTIES = {
    1: Difficulty(number=1, to_find=4, candidates=8, scale=1.5),
    2: Difficulty(number=2, to_find=6, candidates=10, scale=0.75),
    # Small objects fail the detection checks more often, so this one has the most spares.
    3: Difficulty(number=3, to_find=10, candidates=20, scale=0.55),
}
