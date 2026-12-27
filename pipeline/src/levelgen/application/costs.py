"""What the service's runs cost, per level or per day, as CSV."""

import csv
from collections.abc import Iterable
from typing import TextIO

from google.protobuf import json_format

from levelgen.application.ports import DraftStore
from levelgen.log import log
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


def saved_runs(store: DraftStore) -> list[pb.Run]:
    runs: list[pb.Run] = []
    for run_id in store.run_ids():
        saved = store.load_run(run_id)
        if saved is None:
            continue
        try:
            runs.append(json_format.Parse(saved, pb.Run(), ignore_unknown_fields=True))
        except json_format.ParseError:
            log.exception("run.unreadable", run_id=run_id)
    return runs


def level_rows(runs: Iterable[pb.Run]) -> list[Row]:
    rows: list[Row] = []
    for run in sorted(runs, key=lambda run: run.created_at.ToNanoseconds()):
        # A call has no time of its own, so a retried level counts on the day its run was created.
        day = run.created_at.ToDatetime().date().isoformat()
        for level in run.levels:
            pictures = [call for call in level.calls if call.capability == "image"]
            looks = [call for call in level.calls if call.capability == "vision"]
            picture_micros = sum(call.cost_micros for call in pictures)
            vision_micros = sum(call.cost_micros for call in looks)
            rows.append(
                {
                    "day": day,
                    "run_id": run.run_id,
                    "level": level.name,
                    "theme": run.theme,
                    "style": level.style,
                    "difficulty": run.difficulty,
                    "status": pb.LevelStatus.Name(level.status)
                    .removeprefix("LEVEL_STATUS_")
                    .lower(),
                    "pictures": len(pictures),
                    "picture_cost_usd": _usd(picture_micros),
                    "vision_calls": len(looks),
                    "vision_cost_usd": _usd(vision_micros),
                    "total_cost_usd": _usd(picture_micros + vision_micros),
                }
            )
    return rows


def day_rows(levels: Iterable[Row]) -> list[Row]:
    by_day: dict[str, list[Row]] = {}
    for level in levels:
        by_day.setdefault(str(level["day"]), []).append(level)

    rows: list[Row] = []
    for day, of_day in sorted(by_day.items()):
        statuses = [level["status"] for level in of_day]
        built = statuses.count("built")
        micros = sum(round(float(level["total_cost_usd"]) * 1_000_000) for level in of_day)
        rows.append(
            {
                "day": day,
                "levels": len(of_day),
                "built": built,
                "rejected": statuses.count("rejected"),
                "failed": statuses.count("failed"),
                "pictures": sum(int(level["pictures"]) for level in of_day),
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


def _usd(micros: int) -> str:
    return f"{micros / 1_000_000:.6f}"
