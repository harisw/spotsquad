import pytest

from levelgen.domain.geometry import Box


def test_iou() -> None:
    a = Box(0.0, 0.0, 0.2, 0.2)
    assert a.iou(a) == 1
    assert a.iou(Box(0.1, 0.0, 0.3, 0.2)) == pytest.approx(1 / 3)
    assert a.iou(Box(0.5, 0.5, 0.6, 0.6)) == 0
