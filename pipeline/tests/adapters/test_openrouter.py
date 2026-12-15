import base64
import json

import httpx
import pytest

from levelgen.adapters.http import ApiClient
from levelgen.adapters.openrouter import (
    BASE_URL,
    OpenRouterImages,
    OpenRouterVision,
    PaidModelError,
    available_models,
)
from levelgen.domain.detection import BoxFormat


def api(handler: httpx.MockTransport) -> ApiClient:
    return ApiClient(BASE_URL, "test-key", transport=handler)


def test_generate_sends_the_prompt_and_decodes_the_image() -> None:
    seen: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        payload = {"data": [{"b64_json": base64.b64encode(b"PNG").decode()}], "usage": {"cost": 0}}
        return httpx.Response(200, json=payload)

    images = OpenRouterImages(api(httpx.MockTransport(handler)), "acme/painter:free")
    assert images.generate("a market", "3:2").data == b"PNG"
    assert seen[0].url.path == "/api/v1/images"
    body = json.loads(seen[0].content)
    assert (body["model"], body["aspect_ratio"]) == ("acme/painter:free", "3:2")


def test_detect_attaches_the_image_and_reports_who_answered() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        assert body["models"] == ["acme/eyes:free", "acme/backup:free"]
        assert body["messages"][0]["content"][1]["image_url"]["url"].startswith("data:image/png")
        return httpx.Response(
            200,
            json={
                "id": "gen-1",
                "model": "acme/backup:free",  # the first model was down: OpenRouter fell back
                "choices": [{"message": {"content": "[]"}}],
            },
        )

    vision = OpenRouterVision(
        api(httpx.MockTransport(handler)),
        ("acme/eyes:free", "acme/backup:free"),
        BoxFormat.XYXY_1000,
    )
    reply = vision.detect(b"PNG", "find things")
    assert (reply.data, reply.model, reply.request_id) == (b"[]", "acme/backup:free", "gen-1")


def test_paid_models_are_refused_unless_allowed() -> None:
    client = api(httpx.MockTransport(lambda _: httpx.Response(500)))
    with pytest.raises(PaidModelError):
        OpenRouterImages(client, "acme/painter")
    OpenRouterImages(client, "acme/painter", allow_paid=True)  # an explicit opt-in works


def test_available_models_lists_all_image_models_but_only_free_vision_ones() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/images/models"):
            return httpx.Response(200, json={"data": [{"id": "a/paint:free"}, {"id": "a/paid"}]})
        seeing = {"input_modalities": ["text", "image"], "output_modalities": ["text"]}
        blind = {"input_modalities": ["text"], "output_modalities": ["text"]}
        data = [
            {"id": "a/eyes:free", "architecture": seeing},
            {"id": "a/paid-eyes", "architecture": seeing},
            {"id": "a/talk:free", "architecture": blind},
        ]
        return httpx.Response(200, json={"data": data})

    found = available_models(api(httpx.MockTransport(handler)))
    assert found == {"image": ["a/paid", "a/paint:free"], "vision": ["a/eyes:free"]}
