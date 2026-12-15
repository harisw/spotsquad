# /// script
# requires-python = ">=3.14"
# dependencies = ["httpx", "pillow"]
# ///
"""Throwaway spike: can free models draw a cluttered scene and find objects in it?

    uv run spikes/spike.py models
    uv run spikes/spike.py scene-cf "<prompt>"                     -> spikes/out/scene-N.png
    uv run spikes/spike.py scene <image-model> "<prompt>"          -> spikes/out/scene-N.png
    uv run spikes/spike.py find <vision-model> <xyxy|yxyx> <png> "<label>" ["<label>" ...]
                                                                   -> spikes/out/<png>-boxes.png

scene-cf draws with FLUX.1 schnell on Cloudflare Workers AI; scene and find use OpenRouter.
Every call spends free quota. The script stops after MAX_CALLS.
"""

import base64
import io
import json
import os
import sys
from pathlib import Path

import httpx
from PIL import Image, ImageDraw

MAX_CALLS = 15
OUT = Path(__file__).parent / "out"
COUNTER = OUT / ".calls"


def client() -> httpx.Client:
    return httpx.Client(
        base_url="https://openrouter.ai/api/v1",
        headers={"Authorization": f"Bearer {os.environ['OPENROUTER_API_KEY']}"},
        timeout=300,
    )


def cloudflare() -> httpx.Client:
    account = os.environ["CLOUDFLARE_ACCOUNT_ID"]
    return httpx.Client(
        base_url=f"https://api.cloudflare.com/client/v4/accounts/{account}/ai/run/",
        headers={"Authorization": f"Bearer {os.environ['CLOUDFLARE_API_TOKEN']}"},
        timeout=300,
    )


def paid_call(path: str, body: dict, http: httpx.Client | None = None) -> dict:
    used = int(COUNTER.read_text()) if COUNTER.exists() else 0
    if used >= MAX_CALLS:
        sys.exit(f"spike budget used up ({MAX_CALLS} calls). Delete {COUNTER} to reset.")
    COUNTER.write_text(str(used + 1))
    response = (http or client()).post(path, json=body)
    print(response.status_code, response.text[:300] if response.is_error else "")
    response.raise_for_status()
    return response.json()


def models() -> None:
    with client() as http:
        images = http.get("/images/models").json()["data"]
        everything = http.get("/models").json()["data"]
    print("image:", sorted(m["id"] for m in images if m["id"].endswith(":free")))
    print(
        "vision:",
        sorted(
            m["id"]
            for m in everything
            if m["id"].endswith(":free") and "image" in m["architecture"]["input_modalities"]
        ),
    )


def scene(model: str, prompt: str) -> None:
    data = paid_call("/images", {"model": model, "prompt": prompt, "aspect_ratio": "3:2", "n": 1})
    save_scene(data["data"][0]["b64_json"])


def scene_cf(prompt: str) -> None:
    data = paid_call("@cf/black-forest-labs/flux-1-schnell", {"prompt": prompt}, cloudflare())
    print("reply keys:", list(data), "result keys:", list(data.get("result") or {}))
    save_scene(data["result"]["image"])


def save_scene(b64: str) -> None:
    path = OUT / f"scene-{len(list(OUT.glob('scene-*.png'))) + 1}.png"
    image = Image.open(io.BytesIO(base64.b64decode(b64)))
    print("format:", image.format, "size:", image.size)
    image.save(path)
    print("saved", path)


def find(model: str, order: str, png: Path, labels: list[str]) -> None:
    corners = "x_min, y_min, x_max, y_max" if order == "xyxy" else "y_min, x_min, y_max, x_max"
    prompt = (
        "Find every instance of these objects in the image:\n"
        + "\n".join(f"- {label}" for label in labels)
        + f'\n\nAnswer with JSON only: a list of {{"label": ..., "box": [{corners}]}}, 0-1000.'
    )
    url = "data:image/png;base64," + base64.b64encode(png.read_bytes()).decode()
    content = [{"type": "text", "text": prompt}, {"type": "image_url", "image_url": {"url": url}}]
    data = paid_call(
        "/chat/completions", {"model": model, "messages": [{"role": "user", "content": content}]}
    )
    text = data["choices"][0]["message"]["content"]
    print(text)
    items = json.loads(text[text.find("[") : text.rfind("]") + 1])
    image = Image.open(png).convert("RGB")
    draw = ImageDraw.Draw(image)
    for item in items:
        a, b, c, d = (n / 1000 for n in item.get("box") or item["box_2d"])  # some write box_2d
        x1, y1, x2, y2 = (a, b, c, d) if order == "xyxy" else (b, a, d, c)
        w, h = image.size
        draw.rectangle((x1 * w, y1 * h, x2 * w, y2 * h), outline=(230, 0, 0), width=3)
        draw.text((x1 * w, y1 * h - 14), item["label"], fill=(230, 0, 0))
    target = OUT / f"{png.stem}-{order}-boxes.png"
    image.save(target)
    print("saved", target)


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    match sys.argv[1:]:
        case ["models"]:
            models()
        case ["scene-cf", prompt]:
            scene_cf(prompt)
        case ["scene", model, prompt]:
            scene(model, prompt)
        case ["find", model, ("xyxy" | "yxyx") as order, png, *labels] if labels:
            find(model, order, Path(png), labels)
        case _:
            sys.exit(__doc__)
