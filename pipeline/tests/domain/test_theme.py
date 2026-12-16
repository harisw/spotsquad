from collections import Counter
from pathlib import Path

import pytest
from pydantic import ValidationError

from levelgen.domain.theme import Theme, load_theme
from tests.conftest import PIPELINE


@pytest.mark.parametrize("path", sorted((PIPELINE / "themes").glob("*.yaml")), ids=lambda p: p.stem)
def test_every_theme_in_the_repo_is_valid(path: Path) -> None:
    assert load_theme(path).slug == path.stem


def test_an_object_has_the_same_name_in_every_theme() -> None:
    """The catalog keeps one row per slug: a second name would replace the first everywhere."""
    names: dict[str, str] = {}
    for file in (PIPELINE / "themes").glob("*.yaml"):
        for spec in load_theme(file).objects:
            assert names.setdefault(spec.slug, spec.name) == spec.name, spec.slug


def test_no_object_is_in_more_than_four_themes() -> None:
    """Players would see the same few objects again and again."""
    uses: Counter[str] = Counter()
    for file in (PIPELINE / "themes").glob("*.yaml"):
        uses.update(spec.slug for spec in load_theme(file).objects)
    assert [slug for slug, count in uses.items() if count > 4] == []


def test_the_scale_changes_every_size_in_the_prompt(theme: Theme) -> None:
    guitar = theme.objects[0].model_copy(update={"size": 0.12})
    theme = theme.model_copy(update={"landmark_size": 0.20})
    normal, bigger = (theme.scene_text([guitar], scale, "Ink.") for scale in (1.0, 1.5))
    assert "- acoustic guitar (longest side about 12% of" in normal and "at most 20% of" in normal
    assert "- acoustic guitar (longest side about 18% of" in bigger and "at most 30% of" in bigger


def test_the_size_limits_scale_with_the_objects(theme: Theme) -> None:
    rules = theme.rules.model_copy(update={"min_side": 0.03, "max_side": 0.15})
    easy = rules.scaled(2.0)
    assert (easy.min_side, easy.max_side) == (0.06, 0.30)
    assert (easy.area, easy.gap, easy.min_iou) == (rules.area, rules.gap, rules.min_iou)


def test_a_pool_too_small_for_the_hardest_difficulty_is_refused(theme: Theme) -> None:
    data = theme.model_dump()
    data["objects"] = data["objects"][:5]
    with pytest.raises(ValidationError, match="need at least"):
        Theme.model_validate(data)


def test_a_size_the_rules_would_reject_is_refused(theme: Theme) -> None:
    data = theme.model_dump()
    data["objects"][0]["size"] = 0.5
    with pytest.raises(ValidationError, match="guitar: size"):
        Theme.model_validate(data)
