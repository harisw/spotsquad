"""Cloudflare Workers AI adapter for the ImageGenerator port: FLUX.1 schnell, on the free plan.

The free plan gives 10,000 neurons a day, and a 1024x1024 picture at 4 steps costs about 58.
Past the allocation, a free account is refused rather than billed.
"""

import base64
import io

import httpx
from PIL import Image

from levelgen.adapters.http import ApiClient, ProviderError
from levelgen.application.ports import Reply

FLUX_SCHNELL = "@cf/black-forest-labs/flux-1-schnell"
MAX_PROMPT = 2048  # the model's documented limit


def cloudflare_client(
    account_id: str, api_token: str, *, transport: httpx.BaseTransport | None = None
) -> ApiClient:
    return ApiClient(
        f"https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/run/",
        api_token,
        transport=transport,
    )


class CloudflareImages:
    """The ImageGenerator port, through Cloudflare Workers AI."""

    provider = "cloudflare"

    def __init__(self, api: ApiClient, model: str = FLUX_SCHNELL, *, steps: int = 4) -> None:
        self._api = api
        self.model = model
        self._steps = steps  # FLUX.1 schnell allows 1-8; more steps, more detail, more neurons

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        # aspect_ratio is ignored: this model has no size setting and returns a square picture.
        # The selection rules work in fractions of the image, so a square scene is still fine.
        if len(prompt) > MAX_PROMPT:
            raise ValueError(f"prompt is {len(prompt)} characters; the model takes {MAX_PROMPT}")
        data = self._api.post(self.model, {"prompt": prompt, "steps": self._steps})
        result = data.get("result")
        if not data.get("success") or not isinstance(result, dict) or "image" not in result:
            raise ProviderError(f"no image in the reply: {data.get('errors')}")
        return Reply(
            data=_as_png(base64.b64decode(result["image"])),
            provider=self.provider,
            model=self.model,
            prompt=prompt,
            request_id=None,
        )


def _as_png(raw: bytes) -> bytes:
    """The port promises PNG; this model may send JPEG. Convert once, here, at the edge."""
    with Image.open(io.BytesIO(raw)) as image:
        buffer = io.BytesIO()
        image.save(buffer, format="PNG")
    return buffer.getvalue()
