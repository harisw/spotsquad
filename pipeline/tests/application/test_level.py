import json
from collections.abc import Sequence
from dataclasses import replace
from pathlib import Path

import pytest

from levelgen.application.bundle import LevelInfo, RunInfo
from levelgen.application.level import MAX_ATTEMPTS, Built, LevelOutcome, Rejected, build_level
from levelgen.application.ports import QuotaExhaustedError, Reply
from levelgen.application.scene_inspector import MAX_ZOOMS
from levelgen.contract import read_bundle
from levelgen.domain.detection import BoxFormat
from levelgen.domain.geometry import Box
from levelgen.domain.theme import Theme
from tests.conftest import INK, SMALL, FakeDetector, FakeGenerator, seen, spread_out

INFO = LevelInfo(level="market-001", theme="market", difficulty=SMALL.number, seed=42)
RUN = RunInfo(run_id="test-run", generator="levelgen test", git_sha=None)


def build(
    tmp_path: Path, theme: Theme, generator: FakeGenerator, detector: FakeDetector
) -> LevelOutcome:
    return build_level(INFO, tmp_path / "market-001", theme, INK, SMALL, generator, detector, RUN)


def test_builds_a_valid_bundle(tmp_path: Path, theme: Theme) -> None:
    detector = FakeDetector(spread_out(theme.request(INFO.seed, SMALL)))
    outcome = build(tmp_path, theme, FakeGenerator(), detector)

    assert isinstance(outcome, Built)
    manifest, answer = read_bundle(outcome.bundle)
    assert len(answer.placements) == SMALL.to_find
    assert manifest.difficulty == SMALL.number
    assert [s.name for s in manifest.provenance.steps] == [
        "a1-scene.png",
        "a1-detect-1.txt",
        "a1-detect-2.txt",
    ]
    assert (outcome.bundle / "preview.png").exists()


def test_a_second_build_makes_no_calls(tmp_path: Path, theme: Theme) -> None:
    generator = FakeGenerator()
    detector = FakeDetector(spread_out(theme.request(INFO.seed, SMALL)))
    build(tmp_path, theme, generator, detector)
    build(tmp_path, theme, generator, detector)
    assert (len(generator.prompts), detector.calls) == (1, 2)  # all from the step cache


def test_redraws_when_too_few_answers_survive(tmp_path: Path, theme: Theme) -> None:
    requested = theme.request(INFO.seed, SMALL)
    too_few = spread_out(requested)[:2]
    generator = FakeGenerator()
    detector = FakeDetector(too_few, too_few, spread_out(requested))

    outcome = build(tmp_path, theme, generator, detector)

    assert outcome == Built(tmp_path / "market-001" / "bundle", attempts=2)
    first = json.loads((tmp_path / "market-001" / "a1-selection.json").read_text())
    assert len(first["picked"]) == 2 and "not found" in first["rejected"].values()


def test_gives_up_after_the_last_attempt(tmp_path: Path, theme: Theme) -> None:
    outcome = build(tmp_path, theme, FakeGenerator(), FakeDetector([]))
    assert isinstance(outcome, Rejected)
    assert outcome.attempts == MAX_ATTEMPTS
    assert set(outcome.reasons.values()) == {"not found"}


def test_each_reply_is_read_in_its_own_models_box_format(tmp_path: Path, theme: Theme) -> None:
    """The second pass falls back to a model that writes y before x. Both saw the same places."""
    boxes = spread_out(theme.request(INFO.seed, SMALL))
    flipped = [(label, [y1, x1, y2, x2]) for label, (x1, y1, x2, y2) in boxes]

    class FallsBack(FakeDetector):
        def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
            reply = super().detect(png, labels)
            if self.calls == 1:
                return reply
            return replace(reply, model="other-vision", box_format=BoxFormat.YXYX_1000)

    outcome = build(tmp_path, theme, FakeGenerator(), FallsBack(boxes, flipped))

    assert isinstance(outcome, Built) and outcome.attempts == 1
    manifest, _ = read_bundle(outcome.bundle)
    models = [step.model for step in manifest.provenance.steps]
    assert models == ["fake-image", "fake-vision", "other-vision"]
    # From the cache too: the format is kept with the reply.
    assert build(tmp_path, theme, FakeGenerator(), FakeDetector([])) == outcome


def test_an_unreadable_reply_counts_as_seeing_nothing(tmp_path: Path, theme: Theme) -> None:
    class Rambling(FakeDetector):
        def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
            return seen("I think I see a broom.")

    outcome = build(tmp_path, theme, FakeGenerator(), Rambling([]))
    assert isinstance(outcome, Rejected)


def test_no_picture_is_bought_when_nobody_can_check_it(tmp_path: Path, theme: Theme) -> None:
    class Down(FakeDetector):
        def require_available(self) -> None:
            raise QuotaExhaustedError("all models are cooling down")

    generator = FakeGenerator()
    with pytest.raises(QuotaExhaustedError):
        build(tmp_path, theme, generator, Down([]))
    assert generator.prompts == []


def shifted(boxes: list[tuple[str, list[int]]]) -> list[tuple[str, list[int]]]:
    """The same objects, each box half its width too far to the right."""
    result: list[tuple[str, list[int]]] = []
    for label, (x1, y1, x2, y2) in boxes:
        half = (x2 - x1) // 2
        result.append((label, [x1 + half, y1, x2 + half, y2]))
    return result


def close_up(truth: list[int], looked_at: list[int]) -> list[int]:
    """Where the object at `truth` is in the close-up around `looked_at`."""
    frame = Box(*(n / 1000 for n in looked_at)).surroundings(600, 400)
    x1, y1, x2, y2 = (n / 1000 for n in truth)
    return [
        round((x1 - frame.left) / frame.width * 1000),
        round((y1 - frame.top) / frame.height * 1000),
        round((x2 - frame.left) / frame.width * 1000),
        round((y2 - frame.top) / frame.height * 1000),
    ]


def test_a_closer_look_settles_a_dispute(tmp_path: Path, theme: Theme) -> None:
    boxes = spread_out(theme.request(INFO.seed, SMALL))
    moved = [*boxes[:3], *shifted(boxes[3:])]
    zooms: list[list[tuple[str, list[int]]]] = []
    for seen_by_pass in (boxes, moved):
        for (label, truth), (_, looked_at) in zip(boxes[3:], seen_by_pass[3:], strict=True):
            zooms.append([(label, close_up(truth, looked_at))])
    generator = FakeGenerator()
    detector = FakeDetector(boxes, moved, *zooms)

    outcome = build(tmp_path, theme, generator, detector)

    assert isinstance(outcome, Built) and outcome.attempts == 1
    assert (len(generator.prompts), detector.calls) == (1, 2 + 6)  # 3 objects, a zoom per pass
    manifest, _ = read_bundle(outcome.bundle)
    assert sum("-zoom-" in step.name for step in manifest.provenance.steps) == 6


def test_no_closer_look_when_there_are_enough_answers(tmp_path: Path, theme: Theme) -> None:
    boxes = spread_out(theme.request(INFO.seed, SMALL))
    detector = FakeDetector(boxes, [*boxes[:4], *shifted(boxes[4:])])
    assert isinstance(build(tmp_path, theme, FakeGenerator(), detector), Built)
    assert detector.calls == 2


def test_the_close_ups_of_a_picture_are_limited(tmp_path: Path, theme: Theme) -> None:
    boxes = spread_out(theme.request(INFO.seed, SMALL))
    detector = FakeDetector(boxes, shifted(boxes), [], [], [], [], [], [], [], [], [], [], boxes)
    outcome = build(tmp_path, theme, FakeGenerator(), detector)
    assert isinstance(outcome, Built) and outcome.attempts == 2
    assert detector.calls == 2 + MAX_ZOOMS + 2  # all 6 were disputed, which would take 12
