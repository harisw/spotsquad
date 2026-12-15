"""One-off: turn the hand-measured city level (Flyway V3) into a bundle, the contract's fixture.

Run from pipeline/:  uv run python scripts/make_city_fixture.py
"""

from datetime import UTC, datetime
from pathlib import Path

from PIL import Image

from levelgen.contract import (
    Answer,
    HiddenObject,
    Manifest,
    Placement,
    Provenance,
    Region,
    SceneImage,
    Shape,
    read_bundle,
    sha256_of,
)

REPO = Path(__file__).resolve().parents[2]
SOURCE = REPO / "frontend" / "public" / "levels" / "city.png"
TARGET = REPO / "contracts" / "level-bundle" / "v1" / "fixtures" / "city-market"

# slug, prompt label, English name, shape, x, y, w, h: copied from V3__seed_city_market_objects.sql
OBJECTS = [
    ("golden-key", "golden key", "Golden key", Shape.RECT, 0.2988, 0.5907, 0.0344, 0.0374),
    ("broom", "broom", "Broom", Shape.RECT, 0.1250, 0.6533, 0.0563, 0.1037),
    ("glasses", "pair of glasses", "Glasses", Shape.ELLIPSE, 0.8906, 0.7458, 0.0338, 0.0308),
    ("gramophone", "gramophone", "Gramophone", Shape.RECT, 0.1306, 0.7617, 0.0419, 0.0729),
    ("ladder", "wooden ladder", "Ladder", Shape.RECT, 0.6875, 0.7897, 0.0631, 0.1551),
    ("guitar", "acoustic guitar", "Guitar", Shape.RECT, 0.0838, 0.8458, 0.0488, 0.1075),
    ("watering-can", "watering can", "Watering can", Shape.RECT, 0.7869, 0.8963, 0.0444, 0.0570),
    ("paper-plane", "paper plane", "Paper plane", Shape.RECT, 0.5687, 0.9579, 0.0288, 0.0355),
]


def main() -> None:
    TARGET.mkdir(parents=True, exist_ok=True)
    png = SOURCE.read_bytes()
    with Image.open(SOURCE) as image:
        width, height = image.size
    answer = Answer(
        level="city-market",
        placements=[
            Placement(slug=slug, region=Region(shape=shape, x=x, y=y, w=w, h=h))
            for slug, _, _, shape, x, y, w, h in OBJECTS
        ],
    )
    manifest = Manifest(
        level="city-market",
        theme="market",
        image=SceneImage(width=width, height=height, sha256=sha256_of(png)),
        objects=[
            HiddenObject(slug=slug, prompt_label=label, names={"en": name})
            for slug, label, name, *_ in OBJECTS
        ],
        provenance=Provenance(
            run_id="manual",
            generator="hand-measured (Flyway V3)",
            git_sha=None,
            created_at=datetime(2026, 12, 13, tzinfo=UTC),
            seed=0,
            total_cost_micros=0,
            steps=[],
        ),
    )
    (TARGET / "scene.png").write_bytes(png)
    (TARGET / "manifest.json").write_text(
        manifest.model_dump_json(by_alias=True, indent=2) + "\n", encoding="utf-8"
    )
    (TARGET / "answer.json").write_text(
        answer.model_dump_json(by_alias=True, indent=2) + "\n", encoding="utf-8"
    )
    read_bundle(TARGET)
    print(f"wrote {TARGET}")


if __name__ == "__main__":
    main()
