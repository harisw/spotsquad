import pytest

from levelgen.domain.geometry import Box


def test_iou() -> None:
    a = Box(0.0, 0.0, 0.2, 0.2)
    assert a.iou(a) == 1
    assert a.iou(Box(0.1, 0.0, 0.3, 0.2)) == pytest.approx(1 / 3)
    assert a.iou(Box(0.5, 0.5, 0.6, 0.6)) == 0


def test_surroundings_are_a_square_that_stays_in_the_image() -> None:
    frame = Box(0.95, 0.0, 1.0, 0.05).surroundings(600, 400)
    assert (frame.right, frame.top) == (1.0, 0.0)
    assert round(frame.width * 600) == round(frame.height * 400) == 128  # 0.32 of the short side


def test_a_big_box_gets_bigger_surroundings() -> None:
    frame = Box(0.4, 0.4, 0.5, 0.6).surroundings(600, 400)
    assert round(frame.width * 600) == 200  # 2.5 times its 80 pixels


def test_a_box_in_a_frame_is_placed_in_the_whole_image() -> None:
    frame = Box(0.5, 0.0, 1.0, 0.5)
    assert Box(0.5, 0.5, 1.0, 1.0).placed_in(frame) == Box(0.75, 0.25, 1.0, 0.5)
