from collections.abc import Sequence
from datetime import UTC, datetime
from pathlib import Path

from levelgen.application.ports import QuotaExhaustedError, Reply
from levelgen.application.runner import RunSettings, level_seed, run_levels
from levelgen.domain.style import Style
from levelgen.domain.theme import Theme
from tests.conftest import INK, SMALL, FakeDetector, FakeGenerator, spread_out

STYLES = {INK.slug: INK, "oil": Style(slug="oil", look="Oil paint.")}


def settings(levels: int, style: str | None = None) -> RunSettings:
    return RunSettings(
        run_id="run-1",
        theme_file=Path("themes/market.yaml"),
        difficulty=2,
        levels=levels,
        seed=1,
        style=style,
        allow_paid=False,
        git_sha=None,
        started_at=datetime(2026, 12, 14, tzinfo=UTC),
    )


class SeesEverything(FakeDetector):
    """Finds every requested object, whatever the level."""

    def __init__(self, theme: Theme) -> None:
        super().__init__([])
        self._theme = theme

    def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
        asked = [o for o in self._theme.objects if o.label in labels]
        self.replies = [spread_out(asked)]
        return super().detect(png, labels)


def test_builds_every_level_then_resumes_for_free(tmp_path: Path, theme: Theme) -> None:
    generator, detector = FakeGenerator(), SeesEverything(theme)
    first = run_levels(settings(2), theme, STYLES, SMALL, generator, detector, tmp_path, "test")
    again = run_levels(settings(2), theme, STYLES, SMALL, generator, detector, tmp_path, "test")

    assert first.built == ["market-d2-001", "market-d2-002"]
    assert again.skipped == ["market-d2-001", "market-d2-002"]
    assert len(generator.prompts) == 2
    assert (tmp_path / "run.json").exists()


def test_stops_the_run_when_the_quota_is_gone(tmp_path: Path, theme: Theme) -> None:
    class OutOfQuota(FakeGenerator):
        def generate(self, prompt: str, aspect_ratio: str) -> Reply:
            raise QuotaExhaustedError("429")

    report = run_levels(
        settings(3), theme, STYLES, SMALL, OutOfQuota(), FakeDetector([]), tmp_path, "test"
    )
    assert report.stopped_early
    assert report.built == report.failed == []


def test_one_broken_level_does_not_stop_the_others(tmp_path: Path, theme: Theme) -> None:
    class BreaksOnce(FakeGenerator):
        def generate(self, prompt: str, aspect_ratio: str) -> Reply:
            if not self.prompts:
                self.prompts.append(prompt)
                raise ConnectionError("network down")
            return super().generate(prompt, aspect_ratio)

    report = run_levels(
        settings(2), theme, STYLES, SMALL, BreaksOnce(), SeesEverything(theme), tmp_path, "test"
    )
    assert (report.failed, report.built) == (["market-d2-001"], ["market-d2-002"])


def test_level_seeds_are_stable_and_distinct() -> None:
    assert level_seed(1, 3) == level_seed(1, 3)
    assert len({level_seed(1, i) for i in range(100)}) == 100


def test_a_chosen_style_is_used_for_every_level_and_otherwise_each_gets_its_own(
    tmp_path: Path, theme: Theme
) -> None:
    def looks(style: str | None, folder: str) -> set[str]:
        generator = FakeGenerator()
        chosen = settings(8, style)
        run_levels(
            chosen,
            theme,
            STYLES,
            SMALL,
            generator,
            SeesEverything(theme),
            tmp_path / folder,
            "test",
        )
        return {s.slug for s in STYLES.values() for p in generator.prompts if s.look in p}

    assert looks("oil", "chosen") == {"oil"}
    assert looks(None, "random") == {"ink", "oil"}
