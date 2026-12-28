import io
from collections.abc import Sequence
from pathlib import Path

from google.protobuf import json_format

from levelgen.application.costs import (
    DAY_COLUMNS,
    day_rows,
    level_rows,
    write_csv,
)
from levelgen.application.run_state import saved_runs
from levelgen.pb import pipeline_pb2 as pb


class SavedRuns:
    def __init__(self, *saved: str) -> None:
        self._saved = {str(index): json for index, json in enumerate(saved)}

    def run_ids(self) -> list[str]:
        return list(self._saved)

    def load_run(self, run_id: str) -> str | None:
        return self._saved[run_id]

    def save_run(self, run_id: str, json: str) -> None:
        raise AssertionError("an export only reads")

    def save_level(self, run_id: str, level: str, folder: Path) -> None:
        raise AssertionError("an export only reads")

    def save_rejected(self, run_id: str, level: str, pictures: Sequence[Path]) -> None:
        raise AssertionError("an export only reads")


def a_run(run_id: str, created: str, *levels: pb.Level) -> str:
    run = pb.Run(run_id=run_id, theme="market", difficulty=2, levels=levels)
    run.created_at.FromJsonString(created)
    return json_format.MessageToJson(run)


def a_level(status: pb.LevelStatus, *costs: tuple[str, int]) -> pb.Level:
    calls = [
        pb.ModelCall(capability=capability, cost_micros=micros) for capability, micros in costs
    ]
    return pb.Level(name="level", style="pixar", status=status, calls=calls)


def test_a_level_adds_up_its_pictures_and_its_looks() -> None:
    level = a_level(pb.LEVEL_STATUS_BUILT, ("image", 170_000), ("vision", 400), ("image", 180_000))
    store = SavedRuns(a_run("a", "2026-12-24T23:59:00Z", level))

    [row] = level_rows(saved_runs(store))

    assert row["day"] == "2026-12-24"
    assert row["status"] == "built"
    assert row["pictures"] == 2
    assert row["picture_cost_usd"] == "0.350000"
    assert row["vision_calls"] == 1
    assert row["total_cost_usd"] == "0.350400"


def test_a_day_charges_rejected_levels_to_the_built_ones() -> None:
    built = a_level(pb.LEVEL_STATUS_BUILT, ("image", 170_000))
    rejected = a_level(pb.LEVEL_STATUS_REJECTED, ("image", 180_000))
    store = SavedRuns(
        a_run("a", "2026-12-24T01:00:00Z", built),
        a_run("b", "2026-12-24T02:00:00Z", rejected),
        a_run("c", "2026-12-25T01:00:00Z", rejected),
    )

    first, second = day_rows(saved_runs(store))

    assert first["levels"] == 2
    assert first["total_cost_usd"] == "0.350000"
    assert first["cost_per_built_level_usd"] == "0.350000"
    assert second["cost_per_built_level_usd"] == ""


def test_an_unreadable_run_is_left_out() -> None:
    store = SavedRuns("not json", a_run("a", "2026-12-24T01:00:00Z"))

    assert [run.run_id for run in saved_runs(store)] == ["a"]


def test_the_csv_starts_with_its_column_names() -> None:
    out = io.StringIO()

    write_csv(out, DAY_COLUMNS, [])

    assert out.getvalue() == ",".join(DAY_COLUMNS) + "\n"
