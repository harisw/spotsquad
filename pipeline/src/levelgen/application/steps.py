"""Cached steps: every model call's result is stored with the fingerprint of its inputs.

A step runs again only when its inputs change. On a free tier that matters twice: a crashed or
interrupted run resumes without spending requests, and every file on disk says how it was made.
"""

import hashlib
import json
import time
from collections.abc import Callable
from pathlib import Path

from levelgen.application.ports import Reply
from levelgen.contract import Step
from levelgen.domain.detection import BoxFormat
from levelgen.log import log
from levelgen.tracing import tracer

STEP_VERSION = 2  # bump when a step's code changes what it makes: old cache entries go stale


class StepRecord(Step):
    """What is kept on disk about a step: the bundle's record, plus how to read the data again."""

    box_format: BoxFormat | None = None

    def as_step(self) -> Step:
        return Step(**self.model_dump(exclude={"box_format"}))


def fingerprint(**inputs: str | int) -> str:
    """Same inputs, same 64 hex characters. Keys are sorted, so argument order doesn't matter.

    Only strings and numbers: anything else would need a conversion, and a conversion that isn't
    exact (an object's default repr holds its memory address) would quietly break the cache.
    """
    canonical = json.dumps(inputs, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode()).hexdigest()


class StepStore:
    """A folder of artifacts: <name> holds the data, <name>.step.json the record that commits it."""

    def __init__(self, folder: Path) -> None:
        self._folder = folder
        folder.mkdir(parents=True, exist_ok=True)

    def run(
        self,
        name: str,
        *,
        key: str,
        attempt: int,
        call: Callable[[], Reply],
    ) -> tuple[bytes, StepRecord]:
        """Load the step from disk, or make the call once and store what came back."""
        data_path = self._folder / name
        record_path = self._folder / f"{name}.step.json"
        if record_path.exists() and data_path.exists():
            record = StepRecord.model_validate_json(record_path.read_text(encoding="utf-8"))
            if record.fingerprint == key:
                log.info("step.cached", step=name)
                return data_path.read_bytes(), record

        started = time.perf_counter()
        with tracer.start_as_current_span(f"step {name}"):
            reply = call()
        duration_ms = round((time.perf_counter() - started) * 1000)
        record = StepRecord(
            name=name,
            provider=reply.provider,
            model=reply.model,
            prompt=reply.prompt,
            attempt=attempt,
            fingerprint=key,
            cost_micros=reply.cost_micros,
            duration_ms=duration_ms,
            request_id=reply.request_id,
            box_format=reply.box_format,
        )
        log.info("step.done", step=name, model=reply.model, ms=duration_ms)
        _write_atomically(data_path, reply.data)
        # The record goes last. A crash between the two writes leaves no record, so the step
        # simply runs again: the record is the commit, like a database transaction's.
        _write_atomically(record_path, record.model_dump_json(by_alias=True, indent=2).encode())
        return reply.data, record


def _write_atomically(path: Path, data: bytes) -> None:
    """Readers see the old file or the new one, never half of one."""
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_bytes(data)
    temporary.replace(path)
