from levelgen.application.bundle import UNITS, to_region
from levelgen.contract import Shape
from levelgen.domain.geometry import Box


def test_regions_round_outwards_so_they_cover_the_whole_object() -> None:
    box = Box(0.12344, 0.5, 0.20001, 0.6)
    region = to_region(box, Shape.RECT)
    assert region.x <= box.left and region.x + region.w >= box.right
    assert region.x * UNITS == int(region.x * UNITS)  # whole units: 4 decimals


def test_a_box_touching_the_edge_stays_inside_the_image() -> None:
    region = to_region(Box(0.99991, 0.99991, 1.0, 1.0), Shape.ELLIPSE)
    assert region.x + region.w <= 1 and region.y + region.h <= 1
