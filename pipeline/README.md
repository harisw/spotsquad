# levelgen

A Python CLI that turns a theme (`themes/market.yaml`) into hidden-object level bundles
(`scene.png`, `manifest.json`, `answer.json`) for the Spring backend to import.

## Layout

```
src/levelgen/
├── cli.py            the command line
├── gateway.py        models.yaml -> the two model ports. With cli.py, the only code that knows the vendors
├── log.py            structlog setup; any layer may import `log`
├── contract.py       bundle schema v1. Imports nothing of ours
├── domain/           pure: no network, no disk, no clock
│   ├── difficulty.py Difficulty, DIFFICULTIES: how many objects, how big
│   ├── theme.py      Theme, ObjectSpec, Rules, Area, label_key, load_theme
│   ├── geometry.py   Box (iou, near, inside)
│   ├── detection.py  Detection, BoxFormat, detection_prompt, parse_detections
│   └── selection.py  select_answers, Pick, Selection
├── application/      use cases and the ports they need
│   ├── ports.py      ImageGenerator, Detector, BundleStore, Reply, QuotaExhaustedError
│   ├── steps.py      StepStore, fingerprint
│   ├── bundle.py     write_bundle, preview, to_region, approve
│   ├── level.py      build_level
│   └── runner.py     run_levels
└── adapters/         the outside world
    ├── http.py       ApiClient, Throttle, ProviderError, ProviderDownError
    ├── fallback.py   FallbackImageGenerator, FallbackDetector: the next model when one is unavailable
    ├── cloudflare.py
    ├── openrouter.py
    ├── local_store.py  LocalBundleStore: a folder
    └── r2_store.py     R2BundleStore: the private R2 bucket
tests/                mirrors src: tests/domain/, tests/application/, tests/adapters/
```

## The dependency rule

`contract` ← `domain` ← `application` ← `adapters` ← `gateway` ← `cli`: a module may import from the layers
to its left, never from the right. Nothing imports `cli`, and adapters don't import each other
except the shared `http.py`.

Why: the selection rules are the valuable part, and they must not change because a vendor did.
Keeping `domain/` pure makes it fast to test and easy to read. `application/` talks to the outside
only through the Protocols in `ports.py`, so the tests swap in fakes. Only `gateway.py` and `cli.py` know
which vendors are real. `uv run lint-imports` enforces this (see `[tool.importlinter]` in
`pyproject.toml`), like the backend's ArchUnit test.

## Configuration

Settings and secrets come from environment variables. Copy `.env.example` to `.env` (git-ignored)
and fill it in; uv loads it, so there is no python-dotenv and no settings class:

```bash
cp .env.example .env
uv run --env-file .env levelgen models
```

To skip the flag, run `export UV_ENV_FILE=.env` once per shell (uv ≥ 0.4.30).

## Making levels

```bash
uv run --env-file .env levelgen models                    # image models and free vision models: costs no quota
uv run --env-file .env levelgen run --levels 3            # prints the run id
uv run --env-file .env levelgen run --difficulty 3        # 1 easy, 2 normal (default), 3 hard
uv run --env-file .env levelgen run --allow-paid          # needed for models without ":free"
uv run --env-file .env levelgen resume <run-id>           # after a quota stop (exit code 1)
uv run --env-file .env levelgen approve <run-id> market-d2-001                      # to ./approved
uv run --env-file .env levelgen approve <run-id> market-d2-001 --bundle-store r2    # to R2
uv run --env-file .env levelgen --log-json run ...        # JSON log lines, e.g. for jq or Loki
```

### Models

[`models.yaml`](models.yaml) lists the models for images and for vision, best first. When one's limit is used up (429)
or its provider is down (5xx), it rests for as long as the provider says, or an hour, and the next one answers. The run
stops only when all of them are resting. A bad answer never changes the model: the level is simply tried again.

- `free: false` models are skipped without `--allow-paid`.
- `box_format` says how a vision model writes a box. Each model has its own, so a fallback is read correctly.
- The manifest's provenance and the log (`step.done`, `model.cooldown`) say which model answered.
- `--models <file>` uses another list.

### Difficulty

| Difficulty | Objects to find | Objects drawn | Scale |
| --- | --- | --- | --- |
| 1 | 4 | 8 | 1.5 |
| 2 | 6 | 10 | 1.0 |
| 3 | 10 | 18 | 0.7 |

Every size is a fraction of the picture's shorter side. Themes give sizes at scale 1.0, and the
scale multiplies them all: objects, `min_side`, `max_side` and `landmark_size`. To add or tune a
difficulty, edit the table in `domain/difficulty.py`. Levels are named `<theme>-d<difficulty>-<number>`.
A new number also needs the backend's `Difficulty.HARDEST` and the frontend's `DIFFICULTIES`.

Review `work/<run-id>/<level>/bundle/preview.png` before approving.

Approved bundles don't go in Git. `--bundle-store r2` uploads `scene.png`, `answer.json` and
`manifest.json` (last: a bundle with a manifest counts as complete) to the private bucket
`R2_BUNDLES_BUCKET`, where the Spring importer reads them. The answer key is never public: only the
importer copies the scene to the public bucket. `preview.png` stays local.

## Commands

```bash
uv sync                      # creates .venv and installs everything from uv.lock
uv run pytest
uv run ruff check .
uv run ruff format --check .
uv run ty check
uv run lint-imports          # the dependency rule
```
