"""Logging. Library code only uses `log`; the CLI configures it once.

Every line carries the context bound with structlog.contextvars (run_id, level_slug),
so one grep or one Loki query shows everything that happened to one level.
"""

import logging
import sys

import structlog

log = structlog.get_logger("levelgen")


def configure_logging(*, json: bool | None = None, level: int = logging.INFO) -> None:
    """JSON lines for machines (CI, Kubernetes), coloured lines when a person watches a terminal."""
    as_json = (not sys.stderr.isatty()) if json is None else json
    renderer = structlog.processors.JSONRenderer() if as_json else structlog.dev.ConsoleRenderer()
    structlog.configure(
        processors=[
            structlog.contextvars.merge_contextvars,
            structlog.processors.add_log_level,
            structlog.processors.TimeStamper(fmt="iso", utc=True),
            structlog.processors.format_exc_info,
            renderer,
        ],
        wrapper_class=structlog.make_filtering_bound_logger(level),
        logger_factory=structlog.PrintLoggerFactory(file=sys.stderr),
        cache_logger_on_first_use=True,
    )
