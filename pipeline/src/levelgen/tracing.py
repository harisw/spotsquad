"""Tracing. Library code only uses `tracer`; the gRPC server configures where spans go.

Without that configuration every span is a no-op, so the command line and the tests pay nothing.
"""

from opentelemetry import trace

tracer = trace.get_tracer("levelgen")
