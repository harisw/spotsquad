# levelgen

Turns a theme (`themes/market.yaml`) into hidden-object level bundles (`scene.png`, `manifest.json`,
`answer.json`) for the Spring backend to import. It runs as a command line, and as a gRPC service in the cluster.

## Layout

```
src/levelgen/
├── cli.py            the command line
├── grpc_server.py    the gRPC service: translates between gRPC and the queue
├── gateway.py        models.yaml -> the two model ports. With the two above, the only code that knows the vendors
├── log.py            structlog setup; any layer may import `log`
├── tracing.py        the OpenTelemetry `tracer`; any layer may import it
├── pb/               generated from contracts/pipeline/v1 (git-ignored)
├── contract.py       bundle schema v1. Imports nothing of ours
├── domain/           pure: no network, no disk, no clock
│   ├── difficulty.py Difficulty, DIFFICULTIES: how many objects, how big
│   ├── style.py      Style, random_style, load_styles
│   ├── theme.py      Theme, ObjectSpec, Rules, Area, label_key, load_theme
│   ├── geometry.py   Box (iou, near, inside, surroundings)
│   ├── detection.py  Detection, BoxFormat, build_detection_prompt, parse_detections
│   └── selection.py  select_answers, disputed_objects, Pick, Selection
├── application/      use cases and the ports they need
│   ├── ports.py      ImageGenerator, Detector, BundleStore, DraftStore, Reply, QuotaExhaustedError
│   ├── steps.py      StepStore, fingerprint
│   ├── bundle.py     write_bundle, preview, to_region, approve
│   ├── budget.py     CappedGenerator: what a level may cost
│   ├── scene_inspector.py  SceneInspector: two looks at the whole picture, then close-ups
│   ├── level.py      build_level
│   ├── runner.py     run_level, run_levels
│   ├── run_queue.py  RunQueue: the service's queue and its background thread
│   ├── run_builder.py  RunBuilder: makes the levels of one run, drafts to R2
│   ├── run_state.py  what a valid run is, how its status changes, how it is saved
│   └── costs.py      what the service's runs cost, as CSV
└── adapters/         the outside world
    ├── http.py       ApiClient, Throttle, ProviderError, ProviderDownError
    ├── fallback.py   FallbackImageGenerator, FallbackDetector: the next model when one is unavailable
    ├── openrouter.py
    ├── local_store.py  LocalBundleStore: a folder
    └── r2_store.py     R2BundleStore, R2DraftStore: the private R2 buckets
tests/                mirrors src: tests/domain/, tests/application/, tests/adapters/
```

## The dependency rule

`contract` ← `domain` ← `application` ← `adapters` ← `gateway` ← `cli`, `grpc_server`: a module may import from the layers
to its left, never from the right. Nothing imports `cli` or `grpc_server`, and adapters don't import each other
except the shared `http.py`.

Why: the selection rules are the valuable part, and they must not change because a vendor did.
Keeping `domain/` pure makes it fast to test and easy to read. `application/` talks to the outside
only through the Protocols in `ports.py`, so the tests swap in fakes. Only `gateway.py`, `cli.py`
and `grpc_server.py` know which vendors are real. `uv run lint-imports` enforces this (see `[tool.importlinter]` in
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
uv run --env-file .env levelgen run --style storybook     # one from styles.yaml. Default: random for each level
uv run --env-file .env levelgen run --allow-paid          # needed for models without ":free"
uv run --env-file .env levelgen resume <run-id>           # after a quota stop (exit code 1)
uv run --env-file .env levelgen approve <run-id> market-d2-001                      # to ./approved
uv run --env-file .env levelgen approve <run-id> market-d2-001 --bundle-store r2    # to R2
uv run --env-file .env levelgen --log-json run ...        # JSON log lines, e.g. for jq or Loki
```

### Models

[`models.yaml`](models.yaml) lists the models for images and for vision, best first. When one's limit is used up (429)
or its provider is down (5xx, or no connection), it rests for as long as the provider says, or an hour, and the next one answers. The run
stops only when all of them are resting. A bad answer never changes the model: the level is simply tried again.

- `free: false` models are skipped without `--allow-paid`.
- A level may cost $0.35 (`application/budget.py`): a picture and one redraw. The service counts what earlier tries cost
  too, and rejects a level that would go over. The price is only known afterwards, so a single dearer picture gets through.
- Two checks look at the whole picture. If they leave too few answers, objects that both saw in different places get a
  close-up for each check, and the two must still agree. At most 10 close-ups per picture (`application/scene_inspector.py`).
- No picture is bought while every vision model is resting, and a failed level keeps its pictures for the next try.
- `box_format` says how a vision model writes a box. Each model has its own, so a fallback is read correctly.
- The manifest's provenance and the log (`step.done`, `model.cooldown`) say which model answered.
- `--models <file>` uses another list.

### Styles

[`styles.yaml`](styles.yaml) lists how a scene can be drawn: `painted-anime`, `storybook`, `animated-3d`,
`comic-book`, `adult-satire` and `adventure`. Any style goes with any theme. Without a chosen one, each level gets a
random style that depends only on the run's seed. To add a style, add an entry; `look` describes what one would see, and
doesn't name a studio.

### Difficulty

| Difficulty | Objects to find | Objects drawn | Scale |
| --- | --- | --- | --- |
| 1 | 4 | 8 | 1.5 |
| 2 | 6 | 10 | 0.75 |
| 3 | 10 | 20 | 0.55 |

Every size is a fraction of the picture's shorter side. Themes give sizes at scale 1.0, and the
scale multiplies them all: objects, `min_side`, `max_side` and `landmark_size`. To add or tune a
difficulty, edit the table in `domain/difficulty.py`. Levels are named `<theme>-d<difficulty>-<number>`.
A new number also needs the backend's `Difficulty.HARDEST` and the frontend's `DIFFICULTIES`.

Review `work/<run-id>/<level>/bundle/preview.png` before approving.

Approved bundles don't go in Git. `--bundle-store r2` uploads `scene.png`, `answer.json` and
`manifest.json` (last: a bundle with a manifest counts as complete) to the private bucket
`R2_BUNDLES_BUCKET`, where the Spring importer reads them. The answer key is never public: only the
importer copies the scene to the public bucket. `preview.png` stays local.

## The service

`levelgen-server` serves [`contracts/pipeline/v1/pipeline.proto`](../contracts/pipeline/v1/pipeline.proto) on port 9090.

- **One run at a time, the others wait.** `StartRun` answers at once. Up to 10 runs can be waiting or running; one more gets
  `RESOURCE_EXHAUSTED`. After a restart the queue goes on. Only a run that was cut off by a crash fails, because it may be the cause.
- **The caller picks the run id**, so asking twice is harmless. The same id continues an unfinished run: built and
  rejected levels stay as they are.
- **Everything it keeps is in the drafts bucket** (`R2_DRAFTS_BUCKET`): `<run>/run.json` after every change, and
  `<run>/<level>/` with the bundle and its preview, or `rejected-1.png` and `rejected-2.png` when no picture was good enough. Its own disk is scratch space.
- **Levels are named `<run>-<number>`**, because the name becomes the slug in the catalog and must stay unique there.
- **One trace per run**, when `OTEL_EXPORTER_OTLP_ENDPOINT` is set: each level, step and model asked is a span.
- It has no login. In the cluster, a NetworkPolicy lets only the backend in.

```bash
uv run --env-file .env levelgen-server
docker build --build-context contracts=contracts pipeline    # from the repo root: the contract is outside this folder
```

## Costs

What the service's runs cost, as CSV, read from the drafts bucket. It changes nothing and asks no model.

```bash
uv run --env-file .env levelgen costs --out levels.csv           # one row per level
uv run --env-file .env levelgen costs --by day --out days.csv    # one row per day (UTC)
```

A day is the day a run was created. Runs made with `levelgen run` on your own disk are not included.

## Commands

```bash
uv sync                      # creates .venv and installs everything from uv.lock
uv run scripts/generate_proto.py    # the gRPC code: after the first sync, and when the contract changes
uv run pytest
uv run ruff check .
uv run ruff format --check .
uv run ty check
uv run lint-imports          # the dependency rule
```
