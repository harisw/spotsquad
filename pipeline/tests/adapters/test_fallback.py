from collections.abc import Sequence
from datetime import UTC, datetime, timedelta

import pytest

from levelgen.adapters.fallback import FallbackDetector, FallbackImageGenerator
from levelgen.adapters.http import ProviderDownError, ProviderError
from levelgen.application.ports import QuotaExhaustedError, Reply
from tests.conftest import seen


class Clock:
    def __init__(self) -> None:
        self.time = datetime(2026, 12, 16, tzinfo=UTC)

    def __call__(self) -> datetime:
        return self.time


class Painter:
    """Answers, or raises the error it was given. Counts calls: each one would spend quota."""

    provider = "fake"

    def __init__(self, model: str, error: Exception | None = None) -> None:
        self.model = model
        self.error = error
        self.calls = 0

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        self.calls += 1
        if self.error is not None:
            raise self.error
        return Reply(b"PNG", self.provider, self.model, prompt, None)


@pytest.mark.parametrize("error", [QuotaExhaustedError("429"), ProviderDownError("503")])
def test_the_next_model_answers_when_the_first_is_unavailable(error: Exception) -> None:
    images = FallbackImageGenerator([Painter("first", error), Painter("second")])
    assert images.generate("a market", "3:2").model == "second"


def test_a_cooling_model_is_skipped_until_its_time_is_up() -> None:
    clock = Clock()
    first, second = Painter("first", QuotaExhaustedError("429")), Painter("second")
    images = FallbackImageGenerator([first, second], cooldown=timedelta(hours=1), now=clock)
    images.generate("x", "1:1")
    first.error = None  # it would answer again, but nobody knows that yet

    clock.time += timedelta(minutes=59)
    assert images.generate("x", "1:1").model == "second"
    assert first.calls == 1
    clock.time += timedelta(minutes=1)
    assert images.generate("x", "1:1").model == "first"


def test_retry_after_sets_the_cooldown() -> None:
    clock = Clock()
    first = Painter("first", QuotaExhaustedError("429", retry_after=30))
    images = FallbackImageGenerator([first, Painter("second")], now=clock)
    images.generate("x", "1:1")
    first.error = None

    clock.time += timedelta(seconds=30)
    assert images.generate("x", "1:1").model == "first"


def test_the_run_stops_when_every_model_is_cooling_down() -> None:
    first = Painter("first", QuotaExhaustedError("429"))
    second = Painter("second", ProviderDownError("503"))
    images = FallbackImageGenerator([first, second])
    for _ in range(2):
        with pytest.raises(QuotaExhaustedError):
            images.generate("x", "1:1")
    assert (first.calls, second.calls) == (1, 1)  # the second time, nobody was asked


def test_a_bad_answer_is_not_a_reason_to_fall_back() -> None:
    second = Painter("second")
    images = FallbackImageGenerator([Painter("first", ProviderError("no image")), second])
    with pytest.raises(ProviderError):
        images.generate("x", "1:1")
    assert second.calls == 0


def test_the_detector_passes_the_labels_on() -> None:
    class Eyes:
        provider = "fake"
        model = "eyes"

        def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
            return seen(",".join(labels))

    assert FallbackDetector([Eyes()]).detect(b"PNG", ["broom", "key"]).data == b"broom,key"


def test_the_detector_says_when_nobody_would_answer() -> None:
    class Eyes:
        provider, model, calls = "fake", "eyes", 0

        def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
            self.calls += 1
            raise ProviderDownError("503")

    clock, eyes = Clock(), Eyes()
    detector = FallbackDetector([eyes], cooldown=timedelta(hours=1), now=clock)
    detector.require_available()  # nothing is known yet
    with pytest.raises(QuotaExhaustedError):
        detector.detect(b"PNG", ["key"])
    with pytest.raises(QuotaExhaustedError):
        detector.require_available()
    clock.time += timedelta(hours=1)
    detector.require_available()
    assert eyes.calls == 1  # it never asks a model
