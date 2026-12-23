"""Choosing the answers: which detected objects are fair to ask players to find.

A model proposes, this code decides. Every rule here can be measured, so it is a plain function
that gives a reason for every object it turns down: the tests are deterministic, and a reviewer
can read why a level came out the way it did.
"""

import random
from collections.abc import Mapping
from dataclasses import dataclass, field

from levelgen.domain.detection import Detection
from levelgen.domain.geometry import Box
from levelgen.domain.theme import ObjectSpec, Rules, label_key


@dataclass(frozen=True, slots=True)
class Pick:
    spec: ObjectSpec
    box: Box


@dataclass(frozen=True, slots=True)
class Selection:
    picks: tuple[Pick, ...]
    rejected: Mapping[str, str] = field(default_factory=dict)  # slug -> why


def select_answers(
    requested: list[ObjectSpec],
    passes: list[list[Detection]],
    *,
    rules: Rules,
    wanted: int,
    width: int,
    height: int,
    seed: int,
) -> Selection:
    """Keep objects every pass saw exactly once, in the same place, that fit the rules."""
    short = min(width, height)
    rejected: dict[str, str] = {}
    fair: list[Pick] = []
    for spec in requested:
        seen = _boxes_per_pass(spec, passes)
        reason = _unconfirmed(seen, rules.min_iou)
        if reason is None:
            reason = _unfit(seen[0][0], rules, width, height)
        if reason is None:
            fair.append(Pick(spec, seen[0][0]))
        else:
            rejected[spec.slug] = reason

    # Shuffle with the level's seed, so which fair objects win is random but repeatable.
    random.Random(seed).shuffle(fair)
    gap_x, gap_y = rules.gap * short / width, rules.gap * short / height
    picks: list[Pick] = []
    for candidate in fair:
        crowded = _too_close_to(candidate, picks, gap_x, gap_y)
        if crowded is not None:
            rejected[candidate.spec.slug] = f"too close to {crowded.spec.slug}"
        elif len(picks) == wanted:
            rejected[candidate.spec.slug] = "not needed: the level is full"
        else:
            picks.append(candidate)
    return Selection(tuple(picks), rejected)


def disputed_objects(
    requested: list[ObjectSpec], passes: list[list[Detection]], min_iou: float
) -> list[ObjectSpec]:
    """Objects every pass saw exactly once, but not in the same place: worth a closer look.

    Not the ones only some passes saw. Zooming in on one pass's mistake would only confirm it.
    """
    disputed: list[ObjectSpec] = []
    for spec in requested:
        seen = _boxes_per_pass(spec, passes)
        if all(len(boxes) == 1 for boxes in seen) and _worst_iou(seen) < min_iou:
            disputed.append(spec)
    return disputed


def _boxes_per_pass(spec: ObjectSpec, passes: list[list[Detection]]) -> list[list[Box]]:
    key = label_key(spec.label)
    seen: list[list[Box]] = []
    for detections in passes:
        seen.append([d.box for d in detections if d.label == key])
    return seen


def _worst_iou(seen: list[list[Box]]) -> float:
    """How far the passes are apart on an object each of them saw once."""
    first = seen[0][0]
    worst = 1.0
    for boxes in seen[1:]:
        worst = min(worst, first.iou(boxes[0]))
    return worst


def _unconfirmed(seen: list[list[Box]], min_iou: float) -> str | None:
    """Two players can't both be right: an answer must exist once, and its place must be clear."""
    counts = [len(boxes) for boxes in seen]
    if max(counts) == 0:
        return "not found"
    if max(counts) > 1:
        return f"seen {max(counts)} times: the answer would be ambiguous"
    if min(counts) == 0:
        return f"seen by {counts.count(1)} of {len(seen)} passes"
    worst = _worst_iou(seen)
    if worst < min_iou:
        return f"the passes disagree on where it is (IoU {worst:.2f})"
    return None


def _too_close_to(candidate: Pick, picks: list[Pick], gap_x: float, gap_y: float) -> Pick | None:
    for pick in picks:
        if candidate.box.near(pick.box, gap_x, gap_y):
            return pick
    return None


def _unfit(box: Box, rules: Rules, width: int, height: int) -> str | None:
    if not box.inside(rules.area):
        return "outside the play area"
    short = min(width, height)
    sides = sorted((box.width * width / short, box.height * height / short))
    if sides[0] < rules.min_side:
        return f"too small ({sides[0]:.3f} < {rules.min_side})"
    if sides[1] > rules.max_side:
        return f"too big ({sides[1]:.3f} > {rules.max_side})"
    return None
