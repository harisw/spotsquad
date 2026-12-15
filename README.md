# spotsquad

[![CI](https://github.com/harisw/spotsquad/actions/workflows/ci.yml/badge.svg)](https://github.com/harisw/spotsquad/actions/workflows/ci.yml)

A co-op hidden-object game for 1–4 players. One player creates a room and shares the link, the host starts a round, and everyone searches the same scene together. The server judges every click: a find draws a ring on every screen, and a miss costs you a short cooldown. A separate Python pipeline generates new levels with an image model and two vision passes, and nothing it makes reaches players without human review.

<!-- TODO(Hari): demo GIF -->

## How it fits together

```mermaid
flowchart LR
  theme[Theme] --> image
  subgraph pipeline [Level pipeline]
    image[Image model] --> vision[Two vision passes] --> select[Rule-based selection] --> review[Human review]
  end
  review --> r2[(R2)] --> importer[Importer] --> pg[(Postgres)] --> rooms[Spring WebSocket rooms] --> client[WebGL client]
```

| Module | What it is | Stack |
| --- | --- | --- |
| [`backend/`](backend) | Game rules, rooms, level catalog and importer | Java 25, Spring Boot 4, Hibernate, Flyway, PostgreSQL, WebSocket |
| [`frontend/`](frontend/README.md) | Browser client | Next.js 16, TypeScript, WebGL2 |
| [`pipeline/`](pipeline/README.md) | `levelgen`, the level generator CLI | Python 3.14, uv, Pydantic, Typer |
| [`infra/`](infra/README.md) | Storage for bundles and scenes | Terraform, Cloudflare R2 |

The backend generates the REST and WebSocket contracts that the frontend's types come from. The design and its trade-offs are in [docs/architecture.md](docs/architecture.md).

## Run it

You need Docker, JDK 25 and Node 26.

```bash
# terminal 1: the backend. It starts Postgres in Docker and seeds one level
cd backend && ./gradlew bootRun

# terminal 2: the client, on http://localhost:3000
cd frontend
echo "NEXT_PUBLIC_WS_URL=ws://localhost:8080/ws" > .env.local
npm ci && npm run dev
```

To generate levels, see the [pipeline README](pipeline/README.md). To create the buckets, see the [infra README](infra/README.md).

## Status

**Works today:** the co-op game runs locally from lobby to round result, on one hand-seeded level. The backend rules, the contracts, the pipeline's steps and the importer are covered by automated tests.

**Not yet:**

- The image pipeline hasn't produced an approved level end to end. Its tests use fake model replies.
- The importer is tested with a hand-made bundle and a local S3 stand-in, not with a generated level.
- The game isn't deployed. Rooms live in memory, so it runs as a single instance.

## How this was built

I designed the architecture, the domain model and the level-generation approach, and
reviewed every change. Much of the implementation was written with Claude Code under
my direction; the commits it co-wrote carry a `Co-Authored-By` trailer. The commits that
first added the game rules, the level catalog and the pipeline have no trailer, but most
of their code comes from implementation guides that Claude wrote from my design. The
design decisions and their trade-offs are in [docs/architecture.md](docs/architecture.md).
