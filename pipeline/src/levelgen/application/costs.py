"""What the service's runs cost, per level or per day, as CSV."""

import csv
from collections.abc import Iterable
from typing import TextIO

from levelgen.pb import pipeline_pb2 as pb

LEVEL_COLUMNS = (
    "day",
    "run_id",
    "level",
    "theme",
    "style",
    "difficulty",
    "status",
    "pictures",
    "picture_cost_usd",
    "vision_calls",
    "vision_cost_usd",
    "total_cost_usd",
)
DAY_COLUMNS = (
    "day",
    "levels",
    "built",
    "rejected",
    "failed",
    "pictures",
    "total_cost_usd",
    "cost_per_built_level_usd",
)

Row = dict[str, str | int]


def level_rows(runs: Iterable[pb.Run]) -> list[Row]:
    rows: list[Row] = []
    for run in sorted(runs, key=lambda run: run.created_at.ToNanoseconds()):
        for level in run.levels:
            pictures = _calls(level, "image")
            vision_calls = _calls(level, "vision")
            rows.append(
                {
                    "day": _day(run),
                    "run_id": run.run_id,
                    "level": level.name,
                    "theme": run.theme,
                    "style": level.style,
                    "difficulty": run.difficulty,
                    "status": pb.LevelStatus.Name(level.status)
                    .removeprefix("LEVEL_STATUS_")
                    .lower(),
                    "pictures": len(pictures),
                    "picture_cost_usd": _usd(_cost_micros(pictures)),
                    "vision_calls": len(vision_calls),
                    "vision_cost_usd": _usd(_cost_micros(vision_calls)),
                    "total_cost_usd": _usd(_cost_micros(level.calls)),
                }
            )
    return rows


def day_rows(runs: Iterable[pb.Run]) -> list[Row]:
    levels_by_day: dict[str, list[pb.Level]] = {}
    for run in runs:
        if run.levels:
            levels_by_day.setdefault(_day(run), []).extend(run.levels)

    rows: list[Row] = []
    for day, levels in sorted(levels_by_day.items()):
        statuses = [level.status for level in levels]
        built = statuses.count(pb.LEVEL_STATUS_BUILT)
        micros = sum(_cost_micros(level.calls) for level in levels)
        rows.append(
            {
                "day": day,
                "levels": len(levels),
                "built": built,
                "rejected": statuses.count(pb.LEVEL_STATUS_REJECTED),
                "failed": statuses.count(pb.LEVEL_STATUS_FAILED),
                "pictures": sum(len(_calls(level, "image")) for level in levels),
                "total_cost_usd": _usd(micros),
                # Money spent on rejected levels counts too: it's what a built level really costs.
                "cost_per_built_level_usd": _usd(round(micros / built)) if built else "",
            }
        )
    return rows


def write_csv(out: TextIO, columns: tuple[str, ...], rows: Iterable[Row]) -> None:
    writer = csv.DictWriter(out, columns, lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)


def _day(run: pb.Run) -> str:
    """A call has no time of its own, so a retried level counts on the day its run was created."""
    return run.created_at.ToDatetime().date().isoformat()


def _calls(level: pb.Level, capability: str) -> list[pb.ModelCall]:
    return [call for call in level.calls if call.capability == capability]


def _cost_micros(calls: Iterable[pb.ModelCall]) -> int:
    return sum(call.cost_micros for call in calls)


def _usd(micros: int) -> str:
    return f"{micros / 1_000_000:.6f}"
