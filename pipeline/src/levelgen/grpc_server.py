"""The pipeline as a gRPC service: the second way in, next to the command line.

It translates between gRPC and the queue in application/run_queue.py, and wires the service up.
The contract is contracts/pipeline/v1/pipeline.proto.
"""

import os
import signal
import threading
from collections.abc import Iterator
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
from importlib.metadata import version
from pathlib import Path
from typing import Annotated

import grpc
import typer
import yaml
from grpc_health.v1 import health, health_pb2, health_pb2_grpc
from opentelemetry import trace
from opentelemetry.exporter.otlp.proto.http.trace_exporter import OTLPSpanExporter
from opentelemetry.instrumentation.grpc import filters, server_interceptor
from opentelemetry.instrumentation.httpx import HTTPXClientInstrumentor
from opentelemetry.sdk.trace import TracerProvider
from opentelemetry.sdk.trace.export import BatchSpanProcessor
from pydantic import ValidationError

from levelgen.adapters.r2_store import R2DraftStore, r2_client
from levelgen.application.run_builder import RunBuilder
from levelgen.application.run_queue import QueueFullError, RunQueue, UnknownRunError
from levelgen.application.run_state import InvalidRunError
from levelgen.domain.style import load_styles
from levelgen.domain.theme import Theme, load_theme
from levelgen.gateway import load_models, open_models
from levelgen.log import configure_logging, log
from levelgen.pb import pipeline_pb2 as pb
from levelgen.pb import pipeline_pb2_grpc

WORKERS = 16  # each open WatchRun holds one


class PipelineServicer(pipeline_pb2_grpc.LevelPipelineServiceServicer):
    """Translates between gRPC and the queue. Nothing is decided here."""

    def __init__(self, runs: RunQueue) -> None:
        self._runs = runs

    def ListThemes(  # noqa: N802 (gRPC's names)
        self, request: pb.ListThemesRequest, context: grpc.ServicerContext
    ) -> pb.ListThemesResponse:
        return pb.ListThemesResponse(themes=sorted(self._runs.themes))

    def ListStyles(  # noqa: N802
        self, request: pb.ListStylesRequest, context: grpc.ServicerContext
    ) -> pb.ListStylesResponse:
        return pb.ListStylesResponse(styles=sorted(self._runs.styles))

    def StartRun(  # noqa: N802
        self, request: pb.StartRunRequest, context: grpc.ServicerContext
    ) -> pb.StartRunResponse:
        try:
            return pb.StartRunResponse(run=self._runs.start(request))
        except InvalidRunError as error:
            context.abort(grpc.StatusCode.INVALID_ARGUMENT, str(error))
        except QueueFullError as error:
            context.abort(grpc.StatusCode.RESOURCE_EXHAUSTED, str(error))

    def GetRun(  # noqa: N802
        self, request: pb.GetRunRequest, context: grpc.ServicerContext
    ) -> pb.GetRunResponse:
        try:
            return pb.GetRunResponse(run=self._runs.get(request.run_id))
        except UnknownRunError as error:
            context.abort(grpc.StatusCode.NOT_FOUND, str(error))

    def WatchRun(  # noqa: N802
        self, request: pb.WatchRunRequest, context: grpc.ServicerContext
    ) -> Iterator[pb.WatchRunResponse]:
        try:
            for run in self._runs.watch(request.run_id, context.is_active):
                yield pb.WatchRunResponse(run=run)
        except UnknownRunError as error:
            context.abort(grpc.StatusCode.NOT_FOUND, str(error))


def load_themes(folder: Path) -> dict[str, Theme]:
    """Every valid theme by its slug. A broken file costs that theme, not the service."""
    themes: dict[str, Theme] = {}
    for file in sorted(folder.glob("*.yaml")):
        try:
            theme = load_theme(file)
        except (ValidationError, yaml.YAMLError) as error:
            log.error("theme.invalid", file=file.name, error=str(error))
            continue
        themes[theme.slug] = theme
    return themes


def make_server(runs: RunQueue) -> grpc.Server:
    """The service plus gRPC's standard health check, which Kubernetes asks."""
    traced = server_interceptor(filter_=filters.negate(filters.health_check()))
    server = grpc.server(ThreadPoolExecutor(max_workers=WORKERS), interceptors=[traced])
    pipeline_pb2_grpc.add_LevelPipelineServiceServicer_to_server(PipelineServicer(runs), server)
    healthy = health.HealthServicer()
    healthy.set("", health_pb2.HealthCheckResponse.SERVING)
    health_pb2_grpc.add_HealthServicer_to_server(healthy, server)
    return server


def configure_tracing() -> TracerProvider | None:
    """Set up by OpenTelemetry's own OTEL_* variables. Without an endpoint, nothing is traced."""
    names = ("OTEL_EXPORTER_OTLP_ENDPOINT", "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT")
    if not any(os.environ.get(name) for name in names):
        return None
    provider = TracerProvider()
    provider.add_span_processor(BatchSpanProcessor(OTLPSpanExporter()))
    trace.set_tracer_provider(provider)
    HTTPXClientInstrumentor().instrument()
    return provider


app = typer.Typer(help="Serve the pipeline over gRPC.")


@app.command()
def serve(
    openrouter_key: Annotated[str, typer.Option(envvar="OPENROUTER_API_KEY", show_default=False)],
    r2_access_key_id: Annotated[str, typer.Option(envvar="R2_ACCESS_KEY_ID", show_default=False)],
    r2_secret_access_key: Annotated[
        str, typer.Option(envvar="R2_SECRET_ACCESS_KEY", show_default=False)
    ],
    cloudflare_account: Annotated[
        str, typer.Option(envvar="CLOUDFLARE_ACCOUNT_ID", show_default=False)
    ],
    drafts_bucket: Annotated[str, typer.Option(envvar="R2_DRAFTS_BUCKET")] = "hidden-object-drafts",
    models: Annotated[Path, typer.Option(envvar="LEVELGEN_MODELS")] = Path("models.yaml"),
    allow_paid: Annotated[bool, typer.Option(envvar="LEVELGEN_ALLOW_PAID")] = False,
    themes: Path = Path("themes"),
    styles: Path = Path("styles.yaml"),
    work: Annotated[Path, typer.Option(help="Scratch space: losing it is fine.")] = Path("work"),
    git_sha: Annotated[str, typer.Option(envvar="GIT_SHA")] = "",
    port: int = 9090,
) -> None:
    """Serve until SIGTERM. No TLS and no login: the network policy decides who may call."""
    configure_logging()
    tracing = configure_tracing()
    with ExitStack() as clients:
        try:
            generator, detector = open_models(
                load_models(models), openrouter_key, clients, allow_paid=allow_paid
            )
            all_styles = load_styles(styles)
        except (OSError, ValueError) as error:
            raise typer.BadParameter(str(error)) from error
        store = R2DraftStore(
            r2_client(cloudflare_account, r2_access_key_id, r2_secret_access_key), drafts_bucket
        )
        all_themes = load_themes(themes)
        builder = RunBuilder(
            store,
            all_themes,
            all_styles,
            generator,
            detector,
            work,
            generator_name=f"levelgen {version('levelgen')}",
            git_sha=git_sha or None,
        )
        runs = RunQueue(store, all_themes, all_styles, builder)
        try:
            runs.restore()
        except Exception:  # new runs still work without the old ones
            log.exception("queue.not_restored")
        server = make_server(runs)
        server.add_insecure_port(f"[::]:{port}")
        server.start()
        log.info("server.started", port=port, themes=sorted(runs.themes))

        asked_to_stop = threading.Event()
        signal.signal(signal.SIGTERM, lambda *_: asked_to_stop.set())
        signal.signal(signal.SIGINT, lambda *_: asked_to_stop.set())
        while not asked_to_stop.wait(timeout=1):  # Windows only notices Ctrl+C between waits
            pass
        server.stop(grace=1)
        runs.stop()
    if tracing is not None:
        tracing.shutdown()  # sends the spans that are still waiting


def main() -> None:
    app()
