"""OpenRouter adapters for both ports, on free models unless told otherwise.

Free models (ids ending in ":free") cost nothing per token but are limited by requests: about 20
a minute and 50 a day on an account that never bought credits.
"""

import base64

from levelgen.adapters.http import ApiClient, ProviderError
from levelgen.application.ports import Reply
from levelgen.domain.detection import BoxFormat

BASE_URL = "https://openrouter.ai/api/v1/"


class PaidModelError(ValueError):
    """A model id without ":free" was configured, and paid models weren't allowed."""


def openrouter_client(api_key: str) -> ApiClient:
    return ApiClient(BASE_URL, api_key, interval=3.1)  # 3.1 s apart: under 20 a minute


def require_free(models: tuple[str, ...], allow_paid: bool) -> None:
    if allow_paid:
        return
    paid = [m for m in models if not m.endswith(":free")]
    if paid:
        raise PaidModelError(f"not free: {paid}. Pass --allow-paid if you mean it.")


def free_models(api: ApiClient) -> dict[str, list[str]]:
    """Free image and vision models right now. The list changes often: check, don't hardcode."""
    image_models = api.get("images/models")["data"]
    free_image = [m["id"] for m in image_models if m["id"].endswith(":free")]

    free_vision: list[str] = []
    for model in api.get("models")["data"]:
        architecture = model.get("architecture", {})
        reads_images = "image" in architecture.get("input_modalities", [])
        writes_text = "text" in architecture.get("output_modalities", [])
        if model["id"].endswith(":free") and reads_images and writes_text:
            free_vision.append(model["id"])

    return {"image": sorted(free_image), "vision": sorted(free_vision)}


class OpenRouterImages:
    """The ImageGenerator port, through OpenRouter's Images API."""

    provider = "openrouter"

    def __init__(self, api: ApiClient, model: str, *, allow_paid: bool = False) -> None:
        require_free((model,), allow_paid)
        self._api = api
        self.model = model

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        data = self._api.post(
            "images",
            {
                "model": self.model,
                "prompt": prompt,
                "aspect_ratio": aspect_ratio,
                "n": 1,
                "output_format": "png",
            },
        )
        return Reply(
            data=base64.b64decode(data["data"][0]["b64_json"]),
            model=self.model,
            request_id=data.get("id"),
            cost_micros=_micros(data.get("usage")),
        )


class OpenRouterVision:
    """The Detector port, through chat completions with the image attached."""

    provider = "openrouter"

    def __init__(
        self,
        api: ApiClient,
        models: tuple[str, ...],
        box_format: BoxFormat,
        *,
        allow_paid: bool = False,
    ) -> None:
        if not models:
            raise ValueError("configure at least one vision model")
        require_free(models, allow_paid)
        self._api = api
        self._models = models
        self.box_format = box_format

    @property
    def model(self) -> str:
        return ",".join(self._models)

    def detect(self, png: bytes, prompt: str) -> Reply:
        image_url = "data:image/png;base64," + base64.b64encode(png).decode("ascii")
        data = self._api.post(
            "chat/completions",
            {
                "models": list(self._models),  # OpenRouter tries them in order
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
            raise ProviderError(f"no text in the reply from {data.get('model')}")
        return Reply(
            data=content.encode("utf-8"),
            model=data.get("model", self._models[0]),  # which fallback actually answered
            request_id=data.get("id"),
            cost_micros=_micros(data.get("usage")),
        )


def _micros(usage: object) -> int:
    cost: object = usage.get("cost") if isinstance(usage, dict) else None
    return round(float(cost) * 1_000_000) if isinstance(cost, int | float) else 0
