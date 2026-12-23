from pathlib import Path

import pytest

from levelgen.domain.difficulty import DIFFICULTIES
from levelgen.domain.style import Style, load_styles, random_style
from levelgen.domain.theme import load_theme
from tests.conftest import PIPELINE

STYLES = load_styles(PIPELINE / "styles.yaml")


def test_the_committed_styles() -> None:
    assert list(STYLES) == [
        "painted-anime",
        "storybook",
        "animated-3d",
        "comic-book",
        "adult-satire",
        "adventure",
    ]


def test_a_seed_always_gives_the_same_style_and_every_style_gets_its_turn() -> None:
    picked = [random_style(STYLES, seed).slug for seed in range(100)]
    backwards = dict(reversed(STYLES.items()))
    assert picked == [random_style(backwards, seed).slug for seed in range(100)]
    assert set(picked) == set(STYLES)


@pytest.mark.parametrize("style", STYLES.values(), ids=lambda s: s.slug)
@pytest.mark.parametrize("number", DIFFICULTIES)
def test_every_theme_starts_its_prompt_with_the_style(style: Style, number: int) -> None:
    difficulty = DIFFICULTIES[number]
    for file in (PIPELINE / "themes").glob("*.yaml"):
        theme = load_theme(file)
        for seed in range(5):
            text = theme.scene_text(theme.request(seed, difficulty), difficulty.scale, style.look)
            assert text.startswith(style.look)  # some models only read the beginning


@pytest.mark.parametrize(
    "broken", ["[]", "- {slug: a, look: x}\n- {slug: a, look: y}", "- {slug: a}"]
)
def test_a_broken_list_is_refused(tmp_path: Path, broken: str) -> None:
    file = tmp_path / "styles.yaml"
    file.write_text(broken, encoding="utf-8")
    with pytest.raises(ValueError, match=r"styles\.yaml|validation error"):
        load_styles(file)
