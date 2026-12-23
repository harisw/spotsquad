"""Logging. Library code only uses `log`; the CLI configures it once.

Every line carries the context bound with structlog.contextvars (run_id, level_slug),
so one grep or one Loki query shows everything that happened to one level. Inside a span it also
carries the trace_id, which leads from a line to its trace in Grafana.
"""

import logging
import sys

import structlog
from opentelemetry import trace
from structlog.typing import EventDict, WrappedLogger

log = structlog.get_logger("levelgen")


def add_trace(_logger: WrappedLogger, _method: str, event: EventDict) -> EventDict:
    span = trace.get_current_span().get_span_context()
    if span.is_valid:
        event["trace_id"] = trace.format_trace_id(span.trace_id)
        event["span_id"] = trace.format_span_id(span.span_id)
    return event


def configure_logging(*, json: bool | None = None, level: int = logging.INFO) -> None:
    """JSON lines for machines (CI, Kubernetes), coloured lines when a person watches a terminal."""
    as_json = (not sys.stderr.isatty()) if json is None else json
    renderer = structlog.processors.JSONRenderer() if as_json else structlog.dev.ConsoleRenderer()
    structlog.configure(
        processors=[
            structlog.contextvars.merge_contextvars,
            add_trace,
            structlog.processors.add_log_level,
            structlog.processors.TimeStamper(fmt="iso", utc=True),
            structlog.processors.format_exc_info,
            renderer,
        ],
        wrapper_class=structlog.make_filtering_bound_logger(level),
        logger_factory=structlog.PrintLoggerFactory(file=sys.stderr),
    )
