import base64
import io
import json

import httpx
import pytest
from PIL import Image

from levelgen.adapters.cloudflare import FLUX_SCHNELL, CloudflareImages, cloudflare_client
from levelgen.adapters.http import ProviderError


def jpeg(size: tuple[int, int] = (64, 64)) -> bytes:
    buffer = io.BytesIO()
    Image.new("RGB", size, (200, 180, 140)).save(buffer, format="JPEG")
    return buffer.getvalue()


def images(handler: httpx.MockTransport) -> CloudflareImages:
    return CloudflareImages(cloudflare_client("acct-1", "cf-token", transport=handler))


def test_draws_with_flux_and_hands_back_a_png() -> None:
    seen: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        image = base64.b64encode(jpeg()).decode()
        return httpx.Response(200, json={"result": {"image": image}, "success": True, "errors": []})

    reply = images(httpx.MockTransport(handler)).generate("a market", "3:2")

    assert reply.data.startswith(b"\x89PNG")  # converted: the port promises PNG
    assert reply.model == FLUX_SCHNELL
    assert seen[0].url.path == f"/client/v4/accounts/acct-1/ai/run/{FLUX_SCHNELL}"
    assert json.loads(seen[0].content) == {"prompt": "a market", "steps": 4}


def test_a_failed_envelope_is_an_error() -> None:
    body = {"result": None, "success": False, "errors": [{"code": 3036, "message": "limit"}]}
    with pytest.raises(ProviderError, match="limit"):
        images(httpx.MockTransport(lambda _: httpx.Response(200, json=body))).generate("x", "1:1")


def test_a_prompt_over_the_model_limit_is_refused_before_any_request() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        raise AssertionError("no request should be made")

    with pytest.raises(ValueError, match="2048"):
        images(httpx.MockTransport(handler)).generate("x" * 2049, "1:1")
