from itertools import pairwise

from levelgen.domain.difficulty import DIFFICULTIES


def test_each_difficulty_is_harder_than_the_one_before() -> None:
    assert list(DIFFICULTIES) == list(range(1, len(DIFFICULTIES) + 1))
    for easier, harder in pairwise(DIFFICULTIES.values()):
        assert harder.to_find > easier.to_find
        assert harder.scale < easier.scale


def test_rows_match_their_number_and_ask_for_spares() -> None:
    for number, difficulty in DIFFICULTIES.items():
        assert difficulty.number == number
        assert difficulty.candidates > difficulty.to_find
