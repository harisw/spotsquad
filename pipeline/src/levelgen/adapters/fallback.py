"""The model gateway: both model ports over an ordered list of models, best first.

It handles availability only: a used-up quota or a provider that is down moves on to the next model.
A bad answer is not its business: the level logic judges answers and already tries again.
"""

from collections.abc import Callable, Sequence
from datetime import UTC, datetime, timedelta
from typing import Protocol

from levelgen.adapters.http import ProviderDownError
from levelgen.application.ports import ImageGenerator, QuotaExhaustedError, Reply
from levelgen.log import log
from levelgen.tracing import tracer

DEFAULT_COOLDOWN = timedelta(hours=1)  # when the provider doesn't say how long to wait


class _Model(Protocol):
    @property
    def provider(self) -> str: ...
    @property
    def model(self) -> str: ...


class ImageModel(_Model, ImageGenerator, Protocol): ...


class VisionModel(_Model, Protocol):
    def detect(self, png: bytes, labels: Sequence[str]) -> Reply: ...


class _Fallback[M: _Model]:
    """Remembers which models are cooling down. In memory: after a restart, a 429 tells again."""

    def __init__(
        self, models: Sequence[M], cooldown: timedelta, now: Callable[[], datetime]
    ) -> None:
        if not models:
            raise ValueError("configure at least one model")
        self._models = models
        self._cooldown = cooldown
        self._now = now
        self._cooling_until: dict[tuple[str, str], datetime] = {}

    def call(self, ask: Callable[[M], Reply]) -> Reply:
        for model in self._models:
            if self._is_cooling(model):
                continue
            try:
                # One span per model asked, so a trace shows the ones that had to be passed over.
                with tracer.start_as_current_span(
                    f"ask {model.model}",
                    attributes={
                        "gen_ai.provider.name": model.provider,
                        "gen_ai.request.model": model.model,
                    },
                ):
                    return ask(model)
            except (QuotaExhaustedError, ProviderDownError) as error:
                wait = self._cooldown
                if isinstance(error, QuotaExhaustedError) and error.retry_after is not None:
                    wait = timedelta(seconds=error.retry_after)
                until = self._now() + wait
                self._cooling_until[(model.provider, model.model)] = until
                log.warning(
                    "model.cooldown",
                    provider=model.provider,
                    model=model.model,
                    until=until.isoformat(timespec="seconds"),
                    reason=str(error),
                )
        raise self._all_cooling()

    def require_available(self) -> None:
        if all(self._is_cooling(model) for model in self._models):
            raise self._all_cooling()

    def _is_cooling(self, model: M) -> bool:
        until = self._cooling_until.get((model.provider, model.model))
        return until is not None and self._now() < until

    def _all_cooling(self) -> QuotaExhaustedError:
        return QuotaExhaustedError(f"all {len(self._models)} models are cooling down")


def _utc_now() -> datetime:
    return datetime.now(UTC)


class FallbackImageGenerator:
    """The ImageGenerator port over several models."""

    def __init__(
        self,
        models: Sequence[ImageModel],
        *,
        cooldown: timedelta = DEFAULT_COOLDOWN,
        now: Callable[[], datetime] = _utc_now,
    ) -> None:
        self._fallback = _Fallback(models, cooldown, now)

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        return self._fallback.call(lambda model: model.generate(prompt, aspect_ratio))


class FallbackDetector:
    """The Detector port over several models, each with its own box format."""

    def __init__(
        self,
        models: Sequence[VisionModel],
        *,
        cooldown: timedelta = DEFAULT_COOLDOWN,
        now: Callable[[], datetime] = _utc_now,
    ) -> None:
        self._fallback = _Fallback(models, cooldown, now)

    def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
        return self._fallback.call(lambda model: model.detect(png, labels))

    def require_available(self) -> None:
        self._fallback.require_available()
