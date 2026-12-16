import base64
import io
import json

import httpx
from PIL import Image

from levelgen.adapters.http import ApiClient
from levelgen.adapters.openrouter import (
    BASE_URL,
    OpenRouterImages,
    OpenRouterVision,
    available_models,
)
from levelgen.domain.detection import BoxFormat


def api(handler: httpx.MockTransport) -> ApiClient:
    return ApiClient(BASE_URL, "test-key", transport=handler)


def test_generate_sends_the_prompt_and_turns_the_image_into_a_png() -> None:
    seen: list[httpx.Request] = []
    jpeg = io.BytesIO()
    Image.new("RGB", (30, 20)).save(jpeg, format="JPEG")

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        image = base64.b64encode(jpeg.getvalue()).decode()
        payload = {"data": [{"b64_json": image}], "usage": {"cost": 0}}
        return httpx.Response(200, json=payload)

    images = OpenRouterImages(api(httpx.MockTransport(handler)), "acme/painter:free")
    with Image.open(io.BytesIO(images.generate("a market", "3:2").data)) as picture:
        assert (picture.format, picture.size) == ("PNG", (30, 20))
    assert seen[0].url.path == "/api/v1/images"
    body = json.loads(seen[0].content)
    assert (body["model"], body["aspect_ratio"]) == ("acme/painter:free", "3:2")
    assert "output_format" not in body  # Nano Banana doesn't support it


def test_detect_attaches_the_image_and_reports_who_answered() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        assert body["model"] == "acme/eyes:free"
        assert "- broom\n" in body["messages"][0]["content"][0]["text"]
        assert body["messages"][0]["content"][1]["image_url"]["url"].startswith("data:image/png")
        return httpx.Response(
            200,
            json={
                "id": "gen-1",
                "choices": [{"message": {"content": "[]"}}],
            },
        )

    client = api(httpx.MockTransport(handler))
    reply = OpenRouterVision(client, "acme/eyes:free", BoxFormat.YXYX_1000).detect(
        b"PNG", ["broom"]
    )
    assert (reply.data, reply.model, reply.request_id) == (b"[]", "acme/eyes:free", "gen-1")
    assert reply.box_format is BoxFormat.YXYX_1000
    assert "[y_min, x_min, y_max, x_max]" in reply.prompt  # asked in the format it will be read in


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
