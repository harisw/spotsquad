"""What the pipeline needs from the outside world. Adapters implement these; tests fake them.

They are Protocols (structural types): an adapter doesn't inherit from them, it only has to
have the same methods, like a Go interface.
"""

from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

from levelgen.domain.detection import BoxFormat


@dataclass(frozen=True, slots=True)
class Reply:
    """One model call's result, plus what we need to trace it later."""

    data: bytes  # PNG for an image, UTF-8 text for a detection
    model: str  # the model that answered: a fallback list can change it
    request_id: str | None
    cost_micros: int = 0  # US dollars x 1,000,000; free models cost 0


class QuotaExhaustedError(RuntimeError):
    """The provider keeps refusing for today. Stop the run: every further call would fail too."""


class ImageGenerator(Protocol):
    @property
    def provider(self) -> str: ...
    @property
    def model(self) -> str: ...
    def generate(self, prompt: str, aspect_ratio: str) -> Reply: ...


class Detector(Protocol):
    @property
    def provider(self) -> str: ...
    @property
    def model(self) -> str: ...
    @property
    def box_format(self) -> BoxFormat: ...
    def detect(self, png: bytes, prompt: str) -> Reply: ...


# A bundle's importable files, in the order a store must write them. manifest.json goes last:
# a bundle with a manifest counts as complete, so it must not appear before the other two.
BUNDLE_FILES = ("scene.png", "answer.json", "manifest.json")


class BundleStore(Protocol):
    """Where approved bundles go for the importer: a local folder, or a private R2 bucket."""

    def publish(self, level: str, folder: Path) -> str:
        """Store the BUNDLE_FILES from `folder` under `level`. Returns where they went."""
        ...
