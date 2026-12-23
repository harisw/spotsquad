from levelgen.domain.detection import Detection
from levelgen.domain.geometry import Box
from levelgen.domain.selection import Selection, disputed_objects, select_answers
from levelgen.domain.theme import ObjectSpec, Theme

GOOD = Box(0.10, 0.50, 0.15, 0.58)  # inside the play area, a fair size on 600 x 400


def select(theme: Theme, passes: list[list[Detection]], seed: int = 7) -> Selection:
    return select_answers(
        theme.objects[:6],
        passes,
        rules=theme.rules,
        wanted=4,
        width=600,
        height=400,
        seed=seed,
    )


def seen(spec: ObjectSpec, box: Box = GOOD) -> Detection:
    return Detection(spec.label, box)


def row(theme: Theme) -> list[Detection]:
    """The first six objects, side by side and far apart."""
    return [
        seen(o, Box(0.05 + i * 0.15, 0.5, 0.10 + i * 0.15, 0.58))
        for i, o in enumerate(theme.objects[:6])
    ]


def test_keeps_objects_both_passes_agree_on(theme: Theme) -> None:
    result = select(theme, [row(theme), row(theme)])
    assert len(result.picks) == 4
    assert sum(r.startswith("not needed") for r in result.rejected.values()) == 2


def test_an_object_seen_twice_is_never_an_answer(theme: Theme) -> None:
    broom = theme.objects[2]
    twice = [*row(theme), seen(broom, Box(0.8, 0.8, 0.85, 0.88))]
    result = select(theme, [twice, row(theme)])
    assert broom.slug not in {p.spec.slug for p in result.picks}
    assert result.rejected[broom.slug].startswith("seen 2 times")


def test_passes_must_agree_on_where(theme: Theme) -> None:
    guitar = theme.objects[0]
    moved = [
        d if d.label != guitar.label else seen(guitar, Box(0.5, 0.8, 0.55, 0.88))
        for d in row(theme)
    ]
    result = select(theme, [row(theme), moved])
    assert "disagree" in result.rejected[guitar.slug]


def test_one_pass_missing_it_is_not_enough(theme: Theme) -> None:
    result = select(theme, [row(theme), row(theme)[1:]])
    assert result.rejected[theme.objects[0].slug] == "seen by 1 of 2 passes"


def test_size_and_area_rules(theme: Theme) -> None:
    tiny, huge, sky = theme.objects[0], theme.objects[1], theme.objects[2]
    found = [
        seen(tiny, Box(0.10, 0.50, 0.105, 0.51)),
        seen(huge, Box(0.30, 0.40, 0.60, 0.90)),
        seen(sky, Box(0.70, 0.05, 0.75, 0.13)),
    ]
    result = select(theme, [found, found])
    assert result.rejected[tiny.slug].startswith("too small")
    assert result.rejected[huge.slug].startswith("too big")
    assert result.rejected[sky.slug] == "outside the play area"


def test_answers_keep_their_distance(theme: Theme) -> None:
    a, b = theme.objects[0], theme.objects[1]
    found = [seen(a, GOOD), seen(b, Box(0.14, 0.52, 0.19, 0.60))]  # overlaps a
    result = select(theme, [found, found])
    assert len(result.picks) == 1
    assert any(r.startswith("too close to") for r in result.rejected.values())


def test_same_seed_same_answers(theme: Theme) -> None:
    def slugs(seed: int) -> list[str]:
        return [p.spec.slug for p in select(theme, [row(theme), row(theme)], seed).picks]

    assert slugs(1) == slugs(1)
    assert {tuple(slugs(s)) for s in range(10)} != {tuple(slugs(1))}  # the seed does matter


def test_only_objects_that_every_pass_saw_once_are_disputed(theme: Theme) -> None:
    agreed, moved, missed, doubled = theme.objects[:4]
    elsewhere = Box(0.5, 0.8, 0.55, 0.88)
    first = [seen(agreed), seen(moved), seen(missed), seen(doubled)]
    second = [seen(agreed), seen(moved, elsewhere), seen(doubled), seen(doubled, elsewhere)]
    assert disputed_objects(theme.objects[:4], [first, second], 0.5) == [moved]
