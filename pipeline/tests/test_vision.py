import pytest

from levelgen.vision import Box, BoxFormat, DetectionParseError, parse_detections


def test_reads_json_wrapped_in_prose_and_fences() -> None:
    text = 'Sure!\n```json\n[{"label": "Golden Key", "box": [100, 200, 300, 400]}]\n```'
    [found] = parse_detections(text, BoxFormat.XYXY_1000)
    assert found.label == "golden key"  # normalized, so it matches the theme's label
    assert found.box == Box(0.1, 0.2, 0.3, 0.4)


def test_yxyx_puts_y_first() -> None:
    text = '[{"label": "broom", "box": [200, 100, 400, 300]}]'
    [found] = parse_detections(text, BoxFormat.YXYX_1000)
    assert found.box == Box(0.1, 0.2, 0.3, 0.4)


def test_swapped_corners_and_overflow_are_repaired() -> None:
    text = '[{"label": "broom", "box": [300, 400, 100, 1200]}]'
    [found] = parse_detections(text, BoxFormat.XYXY_1000)
    assert found.box == Box(0.1, 0.4, 0.3, 1.0)


def test_malformed_items_are_skipped_not_fatal() -> None:
    text = (
        '[{"label": "broom"}, {"label": "kite", "box": [1, 2, 3]}, "noise",'
        ' {"label": "flat", "box": [100, 100, 100, 200]},'
        ' {"label": "flags", "box": [true, 0, 10, 10]},'
        ' {"label": "violin", "box": [0, 0, 10, 10]}]'
    )
    assert [d.label for d in parse_detections(text, BoxFormat.XYXY_1000)] == ["violin"]


def test_gemini_style_box_2d_is_read_too() -> None:
    text = '[{"label": "broom", "box_2d": [100, 200, 300, 400]}]'
    [found] = parse_detections(text, BoxFormat.XYXY_1000)
    assert found.box == Box(0.1, 0.2, 0.3, 0.4)


@pytest.mark.parametrize(
    "text",
    [
        "I see a broom.",
        "[not json]",
        '{"label": "broom"}',
        '[{"label": "broom", "rectangle": [1, 2, 3, 4]}]',  # a list, but nothing we can read
    ],
)
def test_an_unreadable_reply_is_an_error(text: str) -> None:
    with pytest.raises(DetectionParseError):
        parse_detections(text, BoxFormat.XYXY_1000)


def test_iou() -> None:
    a = Box(0.0, 0.0, 0.2, 0.2)
    assert a.iou(a) == 1
    assert a.iou(Box(0.1, 0.0, 0.3, 0.2)) == pytest.approx(1 / 3)
    assert a.iou(Box(0.5, 0.5, 0.6, 0.6)) == 0
