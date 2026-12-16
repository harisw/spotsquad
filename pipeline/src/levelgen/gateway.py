"""Reads models.yaml and builds the two model ports from it.

Together with cli.py it is the composition root: nothing below knows which vendors exist.
"""

from contextlib import ExitStack
from dataclasses import dataclass
from pathlib import Path
from typing import Literal, Self

import yaml
from pydantic import BaseModel, ConfigDict, Field, model_validator

from levelgen.adapters.cloudflare import CloudflareImages, cloudflare_client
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


class _Entry(BaseModel):
    model_config = ConfigDict(frozen=True, extra="forbid")

    model: str = Field(min_length=1)
    free: bool


class ImageEntry(_Entry):
    provider: Literal["cloudflare", "openrouter"]


class VisionEntry(_Entry):
    provider: Literal["openrouter"]
    box_format: BoxFormat


class ModelList(BaseModel):
    """One ordered list per capability, best first."""

    model_config = ConfigDict(frozen=True, extra="forbid")

    image: list[ImageEntry] = Field(min_length=1)
    vision: list[VisionEntry] = Field(min_length=1)

    @model_validator(mode="after")
    def _free_means_free(self) -> Self:
        for entry in [*self.image, *self.vision]:
            if entry.provider == "openrouter" and entry.free and not is_free(entry.model):
                raise ValueError(f'{entry.model} costs money: free OpenRouter ids end in ":free"')
        return self


@dataclass(frozen=True, slots=True)
class Keys:
    openrouter: str
    cloudflare_account: str
    cloudflare_token: str


def load_models(file: Path) -> ModelList:
    return ModelList.model_validate(yaml.safe_load(file.read_text(encoding="utf-8")))


def open_models(
    models: ModelList, keys: Keys, clients: ExitStack, *, allow_paid: bool
) -> tuple[ImageGenerator, Detector]:
    """Build the ports. Every HTTP client is opened inside `clients`: closing that closes them."""
    image = [entry for entry in models.image if entry.free or allow_paid]
    vision = [entry for entry in models.vision if entry.free or allow_paid]
    if not image or not vision:
        raise ConfigError("no image or vision model left: the others cost money (--allow-paid)")
    if not keys.openrouter:
        raise ConfigError("set OPENROUTER_API_KEY")
    # One client for images and vision: it's one account, so they share one throttle.
    openrouter = clients.enter_context(openrouter_client(keys.openrouter))

    painters: list[ImageModel] = []
    for entry in image:
        match entry.provider:
            case "openrouter":
                painters.append(OpenRouterImages(openrouter, entry.model))
            case "cloudflare":
                if not (keys.cloudflare_account and keys.cloudflare_token):
                    raise ConfigError("set CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_API_TOKEN")
                api = cloudflare_client(keys.cloudflare_account, keys.cloudflare_token)
                painters.append(CloudflareImages(clients.enter_context(api), entry.model))
    eyes: list[VisionModel] = [
        OpenRouterVision(openrouter, entry.model, entry.box_format) for entry in vision
    ]
    return FallbackImageGenerator(painters), FallbackDetector(eyes)
