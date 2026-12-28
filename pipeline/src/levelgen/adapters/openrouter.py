"""OpenRouter adapters for both ports. Each instance serves one model: fallback.py picks one.

Free models (ids ending in ":free") cost nothing per token but are limited by requests: about 20
a minute and 50 a day on an account that never bought credits.
"""

import base64
import io
from collections.abc import Sequence

from PIL import Image

from levelgen.adapters.http import ApiClient, ProviderError
from levelgen.application.ports import Reply
from levelgen.domain.detection import BoxFormat, build_detection_prompt

BASE_URL = "https://openrouter.ai/api/v1/"


def openrouter_client(api_key: str) -> ApiClient:
    return ApiClient(BASE_URL, api_key, interval=3.1)  # 3.1 s apart: under 20 a minute


def is_free(model: str) -> bool:
    return model.endswith(":free")


def available_models(api: ApiClient) -> dict[str, list[str]]:
    """Every image model, paid ones included, and the free vision models.

    The lists change often: check, don't hardcode.
    """
    image_models = [m["id"] for m in api.get("images/models")["data"]]

    free_vision: list[str] = []
    for model in api.get("models")["data"]:
        architecture = model.get("architecture", {})
        reads_images = "image" in architecture.get("input_modalities", [])
        writes_text = "text" in architecture.get("output_modalities", [])
        if is_free(model["id"]) and reads_images and writes_text:
            free_vision.append(model["id"])

    return {"image": sorted(image_models), "vision": sorted(free_vision)}


class OpenRouterImages:
    """The ImageGenerator port, through OpenRouter's Images API."""

    provider = "openrouter"

    def __init__(self, api: ApiClient, model: str) -> None:
        self._api = api
        self.model = model

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        data = self._api.post(
            "images",
            {
                "model": self.model,
                "prompt": prompt,
                "aspect_ratio": aspect_ratio,
                "n": 1,  # no output_format: not every model supports it
            },
        )
        return Reply(
            data=_as_png(base64.b64decode(data["data"][0]["b64_json"])),
            provider=self.provider,
            model=self.model,
            prompt=prompt,
            request_id=data.get("id"),
            cost_micros=_micros(data.get("usage")),
        )


def _as_png(raw: bytes) -> bytes:
    """The port promises PNG; some models send JPEG. Convert once, here, at the edge."""
    with Image.open(io.BytesIO(raw)) as image:
        buffer = io.BytesIO()
        image.save(buffer, format="PNG")
    return buffer.getvalue()


class OpenRouterVision:
    """The Detector port, through chat completions with the image attached."""

    provider = "openrouter"

    def __init__(self, api: ApiClient, model: str, box_format: BoxFormat) -> None:
        self._api = api
        self.model = model
        self._box_format = box_format

    def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
        prompt = build_detection_prompt(labels, self._box_format)
        image_url = "data:image/png;base64," + base64.b64encode(png).decode("ascii")
        data = self._api.post(
            "chat/completions",
            {
                "model": self.model,
                "messages": [
                    {
                        "role": "user",
                        "content": [
                            {"type": "text", "text": prompt},
                            {"type": "image_url", "image_url": {"url": image_url}},
                        ],
                    }
                ],
            },
        )
        content = data["choices"][0]["message"].get("content")
        if not isinstance(content, str):
            raise ProviderError(f"no text in the reply from {self.model}")
        return Reply(
            data=content.encode("utf-8"),
            provider=self.provider,
            model=self.model,
            prompt=prompt,
            request_id=data.get("id"),
            cost_micros=_micros(data.get("usage")),
            box_format=self._box_format,
        )


def _micros(usage: object) -> int:
    cost: object = usage.get("cost") if isinstance(usage, dict) else None
    return round(float(cost) * 1_000_000) if isinstance(cost, int | float) else 0
