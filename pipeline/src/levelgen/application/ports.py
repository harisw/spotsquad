"""What the pipeline needs from the outside world. Adapters implement these; tests fake them.

They are Protocols (structural types): an adapter doesn't inherit from them, it only has to
have the same methods, like a Go interface.
"""

from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

from levelgen.domain.detection import BoxFormat


@dataclass(frozen=True, slots=True)
class Reply:
    """One model call's result, plus what we need to trace it later.

    It says who answered and what they were asked, because only the adapter knows: the model is
    picked per call, and a detection prompt depends on it.
    """

    data: bytes  # PNG for an image, UTF-8 text for a detection
    provider: str
    model: str
    prompt: str
    request_id: str | None
    cost_micros: int = 0  # US dollars x 1,000,000; free models cost 0
    box_format: BoxFormat | None = None  # how to read a detection; None for an image


class QuotaExhaustedError(RuntimeError):
    """No model will answer for now. Stop the run: every further call would fail too."""

    def __init__(self, message: str, *, retry_after: float | None = None) -> None:
        super().__init__(message)
        self.retry_after = retry_after  # seconds, if the provider said so


class RunStoppedError(RuntimeError):
    """Someone asked the run to stop. It can continue later, like one that ran out of quota."""


class ImageGenerator(Protocol):
    def generate(self, prompt: str, aspect_ratio: str) -> Reply: ...


class Detector(Protocol):
    def detect(self, png: bytes, labels: Sequence[str]) -> Reply: ...

    def require_available(self) -> None:
        """Raise QuotaExhaustedError when no model would answer. Asks none, so it costs nothing."""
        ...


# A bundle's importable files, in the order a store must write them. manifest.json goes last:
# a bundle with a manifest counts as complete, so it must not appear before the other two.
BUNDLE_FILES = ("scene.png", "answer.json", "manifest.json")


class BundleStore(Protocol):
    """Where approved bundles go for the importer: a local folder, or a private R2 bucket."""

    def publish(self, level: str, folder: Path) -> str:
        """Store the BUNDLE_FILES from `folder` under `level`. Returns where they went."""
        ...


class DraftStore(Protocol):
    """Where the service keeps its runs, and their levels until someone has reviewed them."""

    def run_ids(self) -> list[str]: ...
    def load_run(self, run_id: str) -> str | None: ...
    def save_run(self, run_id: str, json: str) -> None: ...

    def save_level(self, run_id: str, level: str, folder: Path) -> None:
        """Store the bundle in `folder` and its preview. Here too, the manifest goes last."""
        ...

    def save_rejected(self, run_id: str, level: str, pictures: Sequence[Path]) -> None:
        """Store the pictures that left too few fair answers, for the admin to look at."""
        ...
