"""What one level may cost. Looking at a picture costs under a cent, so only pictures count."""

from collections.abc import Sequence

from levelgen.application.ports import ImageGenerator, Reply

MAX_LEVEL_COST_MICROS = 350_000  # $0.35: a picture and one redraw, at about $0.17 each


class LevelBudgetError(RuntimeError):
    """Another picture would cost the level more than MAX_LEVEL_COST_MICROS."""


class CappedGenerator:
    """The ImageGenerator port for one level: refuses a picture the level can't afford.

    A price is only known afterwards, so the dearest picture so far stands for the next one, and
    the first is always allowed.
    """

    def __init__(self, generator: ImageGenerator, paid: Sequence[int]) -> None:
        self._generator = generator
        self._paid = list(paid)  # each picture's cost, also from earlier tries at this level

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        spent = sum(self._paid)
        if spent + max(self._paid, default=0) > MAX_LEVEL_COST_MICROS:
            raise LevelBudgetError(
                f"${spent / 1e6:.2f} spent: another picture could pass the limit of "
                f"${MAX_LEVEL_COST_MICROS / 1e6:.2f}"
            )
        reply = self._generator.generate(prompt, aspect_ratio)
        self._paid.append(reply.cost_micros)
        return reply
