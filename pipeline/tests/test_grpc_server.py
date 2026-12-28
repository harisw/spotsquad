"""The service through a real gRPC channel on localhost, with fake models and drafts in memory."""

import threading
from collections.abc import Generator, Sequence
from contextlib import contextmanager
from pathlib import Path

import grpc
import pytest
from google.protobuf import json_format
from grpc_health.v1 import health_pb2, health_pb2_grpc
from opentelemetry import trace
from opentelemetry.sdk.trace import TracerProvider
from opentelemetry.sdk.trace.export import SimpleSpanProcessor
from opentelemetry.sdk.trace.export.in_memory_span_exporter import InMemorySpanExporter

from levelgen.application.ports import QuotaExhaustedError, Reply
from levelgen.application.run_builder import RunBuilder
from levelgen.application.run_queue import MAX_RUNS, RunQueue
from levelgen.domain.style import load_styles
from levelgen.domain.theme import ObjectSpec, Theme
from levelgen.grpc_server import load_themes, make_server
from levelgen.pb import pipeline_pb2 as pb
from levelgen.pb.pipeline_pb2_grpc import LevelPipelineServiceStub
from tests.conftest import PIPELINE, FakeGenerator, seen

SECONDS = 20  # the deadline of every call: a hanging test should fail


class MemoryDrafts:
    def __init__(self) -> None:
        self.runs: dict[str, str] = {}
        self.levels: list[str] = []
        self.rejected: dict[str, list[bytes]] = {}

    def run_ids(self) -> list[str]:
        return sorted(self.runs)

    def load_run(self, run_id: str) -> str | None:
        return self.runs.get(run_id)

    def save_run(self, run_id: str, json: str) -> None:
        self.runs[run_id] = json

    def save_level(self, run_id: str, level: str, folder: Path) -> None:
        assert (folder / "manifest.json").exists()
        self.levels.append(f"{run_id}/{level}")

    def save_rejected(self, run_id: str, level: str, pictures: Sequence[Path]) -> None:
        self.rejected[f"{run_id}/{level}"] = [picture.read_bytes() for picture in pictures]


class Eyes:
    """Finds every requested object, in a grid: the real difficulties ask for many."""

    def __init__(self, theme: Theme) -> None:
        self._by_label = {o.label: o for o in theme.objects}

    def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
        asked: list[ObjectSpec] = [self._by_label[label] for label in labels]
        found = []
        for i, spec in enumerate(asked):
            x, y = 40 + (i % 8) * 115, 420 + (i // 8) * 130
            found.append(f'{{"label": "{spec.label}", "box": [{x}, {y}, {x + 60}, {y + 90}]}}')
        return seen("[" + ",".join(found) + "]")

    def require_available(self) -> None:
        pass


class NoEyes(Eyes):
    """Sees nothing, so every picture is rejected."""

    def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
        return seen("[]")


class BrokenEyes(Eyes):
    """Fails with an error that isn't about availability: the level fails, and the run goes on."""

    def detect(self, png: bytes, labels: Sequence[str]) -> Reply:
        raise ConnectionError("HTTP 400")


class Gate(FakeGenerator):
    """Draws only when the test opens it, so a run can be caught in the middle."""

    def __init__(self) -> None:
        super().__init__()
        self.asked = threading.Event()
        self.opened = threading.Event()

    def generate(self, prompt: str, aspect_ratio: str) -> Reply:
        self.asked.set()
        assert self.opened.wait(SECONDS)
        return super().generate(prompt, aspect_ratio)


def queue(
    drafts: MemoryDrafts, generator: FakeGenerator, work: Path, eyes: type[Eyes] = Eyes
) -> RunQueue:
    themes = load_themes(PIPELINE / "themes")
    styles = load_styles(PIPELINE / "styles.yaml")
    detector = eyes(themes["market"])
    builder = RunBuilder(drafts, themes, styles, generator, detector, work, "test", None)
    return RunQueue(drafts, themes, styles, builder)


@contextmanager
def serving(
    drafts: MemoryDrafts, generator: FakeGenerator, work: Path, eyes: type[Eyes] = Eyes
) -> Generator[tuple[LevelPipelineServiceStub, grpc.Channel]]:
    runs = queue(drafts, generator, work, eyes)
    runs.restore()
    server = make_server(runs)
    port = server.add_insecure_port("localhost:0")
    server.start()
    try:
        with grpc.insecure_channel(f"localhost:{port}") as channel:
            yield LevelPipelineServiceStub(channel), channel
    finally:
        server.stop(grace=None)
        runs.stop()


def request(
    run_id: str = "daily-2026-12-19",
    theme: str = "market",
    levels: int = 1,
    difficulty: int = 1,
    style: str = "",
) -> pb.StartRunRequest:
    return pb.StartRunRequest(
        run_id=run_id, theme=theme, levels=levels, seed=7, difficulty=difficulty, style=style
    )


def watch(stub: LevelPipelineServiceStub, run_id: str = "daily-2026-12-19") -> list[pb.Run]:
    events = stub.WatchRun(pb.WatchRunRequest(run_id=run_id), timeout=SECONDS)
    return [event.run for event in events]


def test_lists_the_themes_and_is_healthy(tmp_path: Path) -> None:
    with serving(MemoryDrafts(), FakeGenerator(), tmp_path) as (stub, channel):
        themes = stub.ListThemes(pb.ListThemesRequest(), timeout=SECONDS).themes
        assert themes == sorted(file.stem for file in (PIPELINE / "themes").glob("*.yaml"))
        styles = stub.ListStyles(pb.ListStylesRequest(), timeout=SECONDS).styles
        assert styles == sorted(load_styles(PIPELINE / "styles.yaml"))
        health = health_pb2_grpc.HealthStub(channel)
        answer = health.Check(health_pb2.HealthCheckRequest(), timeout=SECONDS)
        assert answer.status == health_pb2.HealthCheckResponse.SERVING


def test_a_broken_theme_file_is_left_out(tmp_path: Path) -> None:
    (tmp_path / "broken.yaml").write_text("slug: [", encoding="utf-8")
    (tmp_path / "invalid.yaml").write_text("slug: beach", encoding="utf-8")
    good = (PIPELINE / "themes" / "park.yaml").read_text(encoding="utf-8")
    (tmp_path / "park.yaml").write_text(good, encoding="utf-8")
    assert list(load_themes(tmp_path)) == ["park"]


def test_a_run_is_watched_to_its_end_and_leaves_drafts(tmp_path: Path) -> None:
    drafts, gate = MemoryDrafts(), Gate()
    with serving(drafts, gate, tmp_path) as (stub, _):
        started = stub.StartRun(request(levels=2), timeout=SECONDS).run
        gate.opened.set()
        seen_states = watch(stub)

    assert started.status == pb.RUN_STATUS_QUEUED
    last = seen_states[-1]
    assert last.status == pb.RUN_STATUS_SUCCEEDED, last
    assert [level.name for level in last.levels] == ["daily-2026-12-19-001", "daily-2026-12-19-002"]
    assert [(c.capability, c.model) for c in last.levels[0].calls] == [
        ("image", "fake-image"),
        ("vision", "fake-vision"),
        ("vision", "fake-vision"),
    ]
    assert drafts.levels == [f"daily-2026-12-19/{level.name}" for level in last.levels]
    saved = json_format.Parse(drafts.runs["daily-2026-12-19"], pb.Run())
    assert saved == last


def test_the_pictures_of_a_rejected_level_are_kept(tmp_path: Path) -> None:
    drafts = MemoryDrafts()
    with serving(drafts, FakeGenerator(), tmp_path, NoEyes) as (stub, _):
        stub.StartRun(request(), timeout=SECONDS)
        level = watch(stub)[-1].levels[0]
    assert level.status == pb.LEVEL_STATUS_REJECTED
    pictures = drafts.rejected[f"daily-2026-12-19/{level.name}"]
    assert len(pictures) == 2 and all(png.startswith(b"\x89PNG") for png in pictures)
    assert drafts.levels == []  # nothing to review


def test_levels_get_the_chosen_style_or_a_random_one_each(tmp_path: Path) -> None:
    with serving(MemoryDrafts(), FakeGenerator(), tmp_path) as (stub, _):
        stub.StartRun(request("manual-1", levels=2, style="storybook"), timeout=SECONDS)
        chosen = watch(stub, "manual-1")[-1]
        stub.StartRun(request("manual-2", levels=10), timeout=SECONDS)
        surprise = watch(stub, "manual-2")[-1]
    assert (chosen.style, [level.style for level in chosen.levels]) == (
        "storybook",
        ["storybook"] * 2,
    )
    assert surprise.style == ""
    assert len({level.style for level in surprise.levels}) > 1


def test_the_same_id_is_the_same_run(tmp_path: Path) -> None:
    gate = Gate()
    with serving(MemoryDrafts(), gate, tmp_path) as (stub, _):
        first = stub.StartRun(request(), timeout=SECONDS).run
        again = stub.StartRun(request(), timeout=SECONDS).run
        assert again.created_at == first.created_at
        gate.opened.set()
        watch(stub)
        finished = stub.StartRun(request(), timeout=SECONDS).run
        assert finished.status == pb.RUN_STATUS_SUCCEEDED
        assert len(gate.prompts) == 1  # asking again for a finished run costs nothing


def test_runs_wait_for_their_turn_until_the_queue_is_full(tmp_path: Path) -> None:
    drafts, gate = MemoryDrafts(), Gate()
    ids = [f"manual-{number:02d}" for number in range(MAX_RUNS)]
    with serving(drafts, gate, tmp_path) as (stub, _):
        for run_id in ids:
            run = stub.StartRun(request(run_id), timeout=SECONDS).run
            assert run.status == pb.RUN_STATUS_QUEUED
        with pytest.raises(grpc.RpcError) as full:
            stub.StartRun(request("manual-99"), timeout=SECONDS)
        assert full.value.code() is grpc.StatusCode.RESOURCE_EXHAUSTED
        assert "manual-99" not in drafts.runs
        stub.StartRun(request(ids[-1]), timeout=SECONDS)  # one that waits already is no extra one

        gate.opened.set()
        assert watch(stub, ids[-1])[-1].status == pb.RUN_STATUS_SUCCEEDED
        stub.StartRun(request("manual-99"), timeout=SECONDS)  # now there is room
        watch(stub, "manual-99")
    assert drafts.levels == [f"{run_id}/{run_id}-001" for run_id in [*ids, "manual-99"]]


def test_a_failed_run_does_not_hold_up_the_next(tmp_path: Path) -> None:
    class NoQuotaAtFirst(Gate):
        def generate(self, prompt: str, aspect_ratio: str) -> Reply:
            reply = super().generate(prompt, aspect_ratio)
            if len(self.prompts) == 1:
                raise QuotaExhaustedError("all models are cooling down")
            return reply

    gate = NoQuotaAtFirst()
    with serving(MemoryDrafts(), gate, tmp_path) as (stub, _):
        stub.StartRun(request("manual-1"), timeout=SECONDS)
        stub.StartRun(request("manual-2"), timeout=SECONDS)
        gate.opened.set()
        assert watch(stub, "manual-2")[-1].status == pb.RUN_STATUS_SUCCEEDED
        assert watch(stub, "manual-1")[-1].status == pb.RUN_STATUS_FAILED


def test_the_queue_survives_a_restart(tmp_path: Path) -> None:
    drafts = MemoryDrafts()
    gate = Gate()
    before = queue(drafts, gate, tmp_path / "pod-1")
    for run_id in ("manual-2", "manual-1"):  # not in the order of their names
        before.start(request(run_id))
    assert gate.asked.wait(SECONDS)
    stopping = threading.Thread(target=before.stop)
    stopping.start()
    assert before._stopping.wait(SECONDS)
    gate.opened.set()  # the picture in progress is finished, and nothing after it
    stopping.join()
    assert len(gate.prompts) == 1
    for saved in drafts.runs.values():
        assert json_format.Parse(saved, pb.Run()).status == pb.RUN_STATUS_QUEUED

    crashed = pb.Run(run_id="manual-3", status=pb.RUN_STATUS_RUNNING, theme="market")
    drafts.save_run("manual-3", json_format.MessageToJson(crashed))
    with serving(drafts, FakeGenerator(), tmp_path / "pod-2") as (stub, _):
        assert watch(stub, "manual-1")[-1].status == pb.RUN_STATUS_SUCCEEDED
        assert watch(stub, "manual-2")[-1].status == pb.RUN_STATUS_SUCCEEDED
        # It may be what crashed the process, so it isn't tried again by itself.
        assert watch(stub, "manual-3")[-1].status == pb.RUN_STATUS_FAILED
    assert drafts.levels == ["manual-2/manual-2-001", "manual-1/manual-1-001"]


def test_a_run_that_lost_its_process_continues_with_what_is_left(tmp_path: Path) -> None:
    drafts = MemoryDrafts()

    class OneThenNoQuota(FakeGenerator):
        def generate(self, prompt: str, aspect_ratio: str) -> Reply:
            if self.prompts:
                raise QuotaExhaustedError("all models are cooling down")
            return super().generate(prompt, aspect_ratio)

    with serving(drafts, OneThenNoQuota(), tmp_path / "pod-1") as (stub, _):
        stub.StartRun(request(levels=2), timeout=SECONDS)
        stopped = watch(stub)[-1]
    assert stopped.status == pb.RUN_STATUS_FAILED
    assert "cooling down" in stopped.error
    built, waiting = pb.LEVEL_STATUS_BUILT, pb.LEVEL_STATUS_PENDING
    assert [level.status for level in stopped.levels] == [built, waiting]

    # As a crash would leave it: run.json still says the second level is being built.
    stopped.status = pb.RUN_STATUS_RUNNING
    stopped.levels[1].status = pb.LEVEL_STATUS_RUNNING
    drafts.save_run(stopped.run_id, json_format.MessageToJson(stopped))

    generator = FakeGenerator()
    with serving(drafts, generator, tmp_path / "pod-2") as (stub, _):
        found = stub.GetRun(pb.GetRunRequest(run_id=stopped.run_id), timeout=SECONDS).run
        assert found.status == pb.RUN_STATUS_FAILED  # nobody is working on it
        stub.StartRun(request(levels=2), timeout=SECONDS)
        last = watch(stub)[-1]
    assert last.status == pb.RUN_STATUS_SUCCEEDED
    assert len(generator.prompts) == 1  # the first level is already in the bucket


def test_a_retry_reuses_the_picture_it_paid_for(tmp_path: Path) -> None:
    drafts, generator = MemoryDrafts(), FakeGenerator(cost_micros=167_000)
    with serving(drafts, generator, tmp_path, BrokenEyes) as (stub, _):
        for _ in range(5):  # as the hourly job does
            stub.StartRun(request(), timeout=SECONDS)
            level = watch(stub)[-1].levels[0]
            assert level.status == pb.LEVEL_STATUS_FAILED
    assert len(generator.prompts) == 1

    with serving(drafts, generator, tmp_path) as (stub, _):
        stub.StartRun(request(), timeout=SECONDS)
        assert watch(stub)[-1].status == pb.RUN_STATUS_SUCCEEDED
    assert len(generator.prompts) == 1
    assert list(tmp_path.iterdir()) == []  # nothing left to retry, so nothing is kept


def test_a_level_whose_style_was_renamed_gets_another(tmp_path: Path) -> None:
    drafts = MemoryDrafts()
    old = pb.Run(run_id="manual-1", status=pb.RUN_STATUS_FAILED, theme="market", difficulty=1)
    old.levels.add(name="manual-1-001", status=pb.LEVEL_STATUS_FAILED, style="old-name")
    drafts.save_run("manual-1", json_format.MessageToJson(old))
    with serving(drafts, FakeGenerator(), tmp_path) as (stub, _):
        stub.StartRun(request("manual-1"), timeout=SECONDS)
        last = watch(stub, "manual-1")[-1]
    assert last.status == pb.RUN_STATUS_SUCCEEDED
    assert last.levels[0].style in load_styles(PIPELINE / "styles.yaml")


def test_a_level_stops_costing_money_even_when_its_pictures_are_lost(tmp_path: Path) -> None:
    drafts, generator = MemoryDrafts(), FakeGenerator(cost_micros=167_000)
    for pod in range(4):  # each one starts with an empty disk
        with serving(drafts, generator, tmp_path / f"pod-{pod}", BrokenEyes) as (stub, _):
            stub.StartRun(request(), timeout=SECONDS)
            level = watch(stub)[-1].levels[0]
    assert len(generator.prompts) == 2
    assert level.status == pb.LEVEL_STATUS_REJECTED
    assert "budget: $0.33 spent" in level.error


@pytest.mark.parametrize(
    "wrong",
    [
        request("../elsewhere"),
        request(""),
        request(theme="moon"),
        request(levels=0),
        request(levels=1000),
        request(difficulty=9),
        request(style="cubist"),
    ],
)
def test_a_wrong_request_starts_nothing(tmp_path: Path, wrong: pb.StartRunRequest) -> None:
    drafts = MemoryDrafts()
    with (
        serving(drafts, FakeGenerator(), tmp_path) as (stub, _),
        pytest.raises(grpc.RpcError) as refused,
    ):
        stub.StartRun(wrong, timeout=SECONDS)
    assert refused.value.code() is grpc.StatusCode.INVALID_ARGUMENT
    assert drafts.runs == {}


def test_an_unknown_run_is_not_found(tmp_path: Path) -> None:
    with serving(MemoryDrafts(), FakeGenerator(), tmp_path) as (stub, _):
        with pytest.raises(grpc.RpcError) as missing:
            stub.GetRun(pb.GetRunRequest(run_id="manual-1"), timeout=SECONDS)
        assert missing.value.code() is grpc.StatusCode.NOT_FOUND
        with pytest.raises(grpc.RpcError) as missing:
            watch(stub, "manual-1")
        assert missing.value.code() is grpc.StatusCode.NOT_FOUND


def test_the_background_work_belongs_to_the_callers_trace(tmp_path: Path) -> None:
    exporter = InMemorySpanExporter()
    provider = TracerProvider()
    provider.add_span_processor(SimpleSpanProcessor(exporter))
    trace.set_tracer_provider(provider)  # only once per process, so only this test may do it
    caller = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"
    with serving(MemoryDrafts(), FakeGenerator(), tmp_path) as (stub, _):
        stub.StartRun(request(), timeout=SECONDS, metadata=[("traceparent", caller)])
        last = watch(stub)[-1]

    assert last.trace_id == "0af7651916cd43dd8448eb211c80319c"
    names = set()
    for span in exporter.get_finished_spans():
        context = span.get_span_context()
        if context is not None and trace.format_trace_id(context.trace_id) == last.trace_id:
            names.add(span.name)
    assert {"level daily-2026-12-19-001", "step a1-scene.png", "step a1-detect-1.txt"} <= names
