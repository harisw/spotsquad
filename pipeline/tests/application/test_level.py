import json
from pathlib import Path

from levelgen.application.bundle import LevelInfo, RunInfo
from levelgen.application.level import MAX_ATTEMPTS, Built, LevelOutcome, Rejected, build_level
from levelgen.application.ports import Reply
from levelgen.contract import read_bundle
from levelgen.domain.theme import Theme
from tests.conftest import SMALL, FakeDetector, FakeGenerator, spread_out

INFO = LevelInfo(level="market-001", theme="market", difficulty=SMALL.number, seed=42)
RUN = RunInfo(run_id="test-run", generator="levelgen test", git_sha=None)


def build(
    tmp_path: Path, theme: Theme, generator: FakeGenerator, detector: FakeDetector
) -> LevelOutcome:
    return build_level(INFO, tmp_path / "market-001", theme, SMALL, generator, detector, RUN)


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


def test_an_unreadable_reply_counts_as_seeing_nothing(tmp_path: Path, theme: Theme) -> None:
    class Rambling(FakeDetector):
        def detect(self, png: bytes, prompt: str) -> Reply:
            return Reply(b"I think I see a broom.", self.model, None)

    outcome = build(tmp_path, theme, FakeGenerator(), Rambling([]))
    assert isinstance(outcome, Rejected)
