import pytest

from levelgen.application.budget import CappedGenerator, LevelBudgetError
from tests.conftest import FakeGenerator


def test_a_level_can_pay_for_one_redraw_and_no_more() -> None:
    painter = FakeGenerator(cost_micros=167_000)
    capped = CappedGenerator(painter, paid=[])
    capped.generate("a market", "3:2")
    capped.generate("a market", "3:2")
    with pytest.raises(LevelBudgetError, match=r"\$0.33 spent"):
        capped.generate("a market", "3:2")
    assert len(painter.prompts) == 2


def test_pictures_of_an_earlier_try_count() -> None:
    painter = FakeGenerator(cost_micros=167_000)
    with pytest.raises(LevelBudgetError):
        CappedGenerator(painter, paid=[167_000, 167_000]).generate("a market", "3:2")
    assert painter.prompts == []


def test_free_pictures_have_no_limit() -> None:
    capped = CappedGenerator(FakeGenerator(), paid=[0] * 50)
    assert capped.generate("a market", "3:2").cost_micros == 0
