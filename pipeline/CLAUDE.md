# Level pipeline (`pipeline/`): instructions for Claude

`levelgen` is a Python service and CLI that turns a theme into hidden-object level bundles (`scene.png`, `manifest.json`,
`answer.json`) that the Spring backend imports. **Readable, simple code beats clever code, every time.**

The layout, configuration and CLI usage are in `README.md`. The root `CLAUDE.md`'s commit rules apply here too.

## Commands

```bash
# from pipeline/
uv sync
uv run python scripts/generate_proto.py   # gRPC code from ../contracts; git-ignored, needed before the checks
uv run pytest
uv run ruff check .
uv run ruff format --check .
uv run ty check
uv run lint-imports            # the dependency rule
```

A change is done when all of these pass.

## Architecture

- **Dependency rule:** `contract` ← `domain` ← `application` ← `adapters` ← `gateway` ← `cli` and `grpc_server`, enforced by import-linter in `pyproject.toml`.
  Nothing imports `cli` or `grpc_server`, and adapters don't import each other except `http.py`. Any layer may import `log`.
- `domain/` is pure: no network, no disk, no clock. `load_theme` is the one exception, and says why.
- `application/` reaches the outside only through the Protocols in `ports.py`.
- `gateway.py` builds the models from `models.yaml`: the only module that knows the vendors.
- **The model looks, the code picks.** Vision models only report boxes; plain Python decides which objects are fair answers.
- Every paid or rate-limited call is cached on disk with a fingerprint of its inputs, so a resume never repeats it.
- **The record is the commit:** write or upload `manifest.json` last. A bundle without one is incomplete.
- **The answer key is never public.** Bundles go to the private bucket; only the importer copies scenes to the public one.

## Code style

- Prefer a plain `for` loop with a named variable over a comprehension that does two things, `next(... for ...)` or the walrus operator. One idea per line.
- Functions do one thing at one level of abstraction. Names say intent. Comments say **why**, never what.
- No new abstractions without two real implementations.
- Dependencies and the virtual environment go through `uv`: no `pip`, no `python -m venv`, no python-dotenv. Settings reach the CLI through Typer's `envvar=`.

## Tests

- `tests/` mirrors `src/`. Tests make no network calls and need no secrets: fakes for the ports, `httpx.MockTransport` for HTTP, botocore's `Stubber` for R2.
- Keep `contracts/level-bundle/v1/fixtures/city-market/` in Git: it's the contract test both languages read, not level data.

## When to stop and ask

- A change would alter the selection rules or the bundle contract (schema v1).
- Anything needs real credentials, a real API call or paid services.
- Never commit `.env`, `.venv/`, `work/`, `approved/` or credentials.
