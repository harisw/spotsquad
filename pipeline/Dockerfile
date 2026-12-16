# The gRPC contract lives outside this folder, so the build needs a second context. From the repo root:
#   docker build --build-context contracts=contracts pipeline
FROM python:3.14-slim AS build
COPY --from=ghcr.io/astral-sh/uv:0.13 /uv /usr/local/bin/uv
WORKDIR /app
COPY . .
COPY --from=contracts pipeline /contracts/pipeline
RUN uv run --locked --only-group dev scripts/generate_proto.py && rm -rf .venv
# --no-editable puts levelgen itself in .venv, so the runtime stage needs no sources.
RUN uv sync --locked --no-dev --no-editable

FROM python:3.14-slim AS runtime
# Security fixes the base image doesn't have yet. CI never caches this stage, so they stay current.
RUN apt-get update && apt-get upgrade --yes && rm -rf /var/lib/apt/lists/*
# levelgen runs from its own .venv, and the libraries bundled in pip would be more to patch.
RUN pip uninstall --yes --root-user-action=ignore pip
WORKDIR /app
COPY --from=build /app/.venv ./.venv
COPY themes ./themes
COPY models.yaml styles.yaml ./
ENV PATH="/app/.venv/bin:$PATH" PYTHONUNBUFFERED=1
# Each level records the commit that made it.
ARG GIT_SHA=""
ENV GIT_SHA=$GIT_SHA
# Runs and approved bundles are written here. Mount volumes to keep them.
RUN mkdir work approved && chown 10001:10001 work approved
USER 10001:10001
ENTRYPOINT ["levelgen"]
