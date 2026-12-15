import json

import pytest
from pydantic import ValidationError

from levelgen.contract import (
    Answer,
    BundleError,
    HiddenObject,
    Placement,
    Region,
    Shape,
    check_consistent,
    json_schemas,
    read_bundle,
)
from tests.conftest import CONTRACTS


def test_region_must_stay_inside_the_image() -> None:
    with pytest.raises(ValidationError, match="inside the image"):
        Region(shape=Shape.RECT, x=0.9, y=0.1, w=0.2, h=0.1)


def test_an_object_appears_once_per_level() -> None:
    region = Region(shape=Shape.RECT, x=0.1, y=0.1, w=0.1, h=0.1)
    with pytest.raises(ValidationError, match="only once"):
        Answer(level="market-001", placements=[Placement(slug="broom", region=region)] * 2)


def test_every_object_needs_an_english_name() -> None:
    with pytest.raises(ValidationError, match="English"):
        HiddenObject(slug="broom", prompt_label="broom", names={"de": "Besen"})


def test_json_uses_camel_case_like_jackson() -> None:
    answer = Answer(
        level="market-001",
        placements=[
            Placement(slug="broom", region=Region(shape=Shape.RECT, x=0.1, y=0.1, w=0.1, h=0.1))
        ],
    )
    assert '"schemaVersion":1' in answer.model_dump_json(by_alias=True)


def test_the_committed_schemas_match_the_models() -> None:
    for name, schema in json_schemas().items():
        committed = CONTRACTS / f"{name}.schema.json"
        assert committed.exists(), f"run: uv run levelgen schemas {CONTRACTS}"
        assert json.loads(committed.read_text(encoding="utf-8")) == schema, (
            f"{committed.name} is out of date: run uv run levelgen schemas {CONTRACTS} "
            "and commit it"
        )


def test_the_fixture_bundle_is_valid() -> None:
    manifest, answer = read_bundle(CONTRACTS / "fixtures" / "city-market")
    assert len(manifest.objects) == len(answer.placements) == 8
    assert manifest.difficulty == 2  # the fixture is older than the field


def test_manifest_and_answer_must_list_the_same_objects() -> None:
    manifest, answer = read_bundle(CONTRACTS / "fixtures" / "city-market")
    fewer = answer.model_copy(update={"placements": answer.placements[1:]})
    with pytest.raises(BundleError, match="without a placement"):
        check_consistent(manifest, fewer)
