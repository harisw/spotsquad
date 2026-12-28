"""Reads models.yaml and builds the two model ports from it.

Together with cli.py it is the composition root: nothing below knows which vendors exist.
"""

from contextlib import ExitStack
from pathlib import Path
from typing import Literal, Self

import yaml
from pydantic import BaseModel, ConfigDict, Field, model_validator

from levelgen.adapters.fallback import (
    FallbackDetector,
    FallbackImageGenerator,
    ImageModel,
    VisionModel,
)
from levelgen.adapters.openrouter import (
    OpenRouterImages,
    OpenRouterVision,
    is_free,
    openrouter_client,
)
from levelgen.application.ports import Detector, ImageGenerator
from levelgen.domain.detection import BoxFormat


class ConfigError(ValueError):
    """models.yaml and the keys in the environment don't add up to a working set of models."""


class ModelEntry(BaseModel):
    model_config = ConfigDict(frozen=True, extra="forbid")

    provider: Literal["openrouter"]
    model: str = Field(min_length=1)
    free: bool


class VisionEntry(ModelEntry):
    box_format: BoxFormat


class ModelList(BaseModel):
    """One ordered list per capability, best first."""

    model_config = ConfigDict(frozen=True, extra="forbid")

    image: list[ModelEntry] = Field(min_length=1)
    vision: list[VisionEntry] = Field(min_length=1)

    @model_validator(mode="after")
    def _free_means_free(self) -> Self:
        for entry in [*self.image, *self.vision]:
            if entry.free and not is_free(entry.model):
                raise ValueError(f'{entry.model} costs money: free OpenRouter ids end in ":free"')
        return self


def load_models(file: Path) -> ModelList:
    return ModelList.model_validate(yaml.safe_load(file.read_text(encoding="utf-8")))


def open_models(
    models: ModelList, openrouter_key: str, clients: ExitStack, *, allow_paid: bool
) -> tuple[ImageGenerator, Detector]:
    """Build the ports. The HTTP client is opened inside `clients`, which closes it."""
    image_entries = [entry for entry in models.image if entry.free or allow_paid]
    vision_entries = [entry for entry in models.vision if entry.free or allow_paid]
    if not image_entries or not vision_entries:
        raise ConfigError("no image or vision model left: the others cost money (--allow-paid)")
    if not openrouter_key:
        raise ConfigError("set OPENROUTER_API_KEY")
    # One client for images and vision: it's one account, so they share one throttle.
    openrouter = clients.enter_context(openrouter_client(openrouter_key))

    image_models: list[ImageModel] = [
        OpenRouterImages(openrouter, entry.model) for entry in image_entries
    ]
    vision_models: list[VisionModel] = [
        OpenRouterVision(openrouter, entry.model, entry.box_format) for entry in vision_entries
    ]
    return FallbackImageGenerator(image_models), FallbackDetector(vision_models)
