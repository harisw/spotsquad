# 🔍 spotsquad

[![CI](https://github.com/harisw/spotsquad/actions/workflows/ci.yml/badge.svg)](https://github.com/harisw/spotsquad/actions/workflows/ci.yml)
[![OWASP scan](https://github.com/harisw/spotsquad/actions/workflows/owasp.yml/badge.svg)](https://github.com/harisw/spotsquad/actions/workflows/owasp.yml)
[![Play it live](https://img.shields.io/website?url=https%3A%2F%2Fspotsquad.harisw.com&label=play%20it%20live)](https://spotsquad.harisw.com)

**A co-op hidden-object game for you and up to three friends, right in the browser.**

Open a room, share the link, and search the same crowded scene together. Spot the golden key before anyone else and a ring lights up on every screen. Click on nothing and you sit out for two seconds, so no wild guessing. The round ends when your squad has found everything, or when the clock runs out.

![Two players search the same park scene: finds show up for both, a wrong click costs two seconds, and the round ends when all six objects are found](docs/demo.gif)

## Features

- **Play together in real time.** Finds, misses and players joining show up on every screen over WebSocket.
- **Pick your challenge.** Three difficulties, and two modes: cozy has no clock, time attack gives you two minutes. Stuck? The room has three hints per level, or the host can give up, and everyone sees the answers.
- **Or play solo.** A solo room has one seat and no invite link.
- **Learn the words.** A button next to an object explains what it is.
- **No sign-up.** Pick a nickname, create a room, send the link.
- **The server is the referee.** It judges every click, keeps the time, and never sends the answers to the browser before the round is over. If four players click the same object at once, exactly one gets the credit.
- **Scenes drawn with WebGL2.** A fragment shader draws the picture and the rings around found objects.
- **A puzzle of the day.** Each day has its own level, and a room offers the last seven on a calendar.
- **A level generator.** A Python service asks an image model for a scene, has vision models find the objects in it, and picks the fair ones with plain code. It makes drafts for the coming days by itself. A human approves each level on a page behind a password and a passkey.

## Architecture

```mermaid
flowchart LR
  subgraph make [Making levels: Python]
    theme[Theme] --> image[Image model] --> vision[Two vision passes] --> select[Rule-based selection]
  end
  subgraph curate [Curating: Spring]
    daily[Hourly check] --> runs[Runs]
    admin[Admin pages] --> runs
    admin -- approve --> importer[Importer]
  end
  subgraph play [Playing: Spring and Next.js]
    pg[(Postgres)] --> rooms[Spring WebSocket rooms, 3 replicas] <--> client[WebGL client]
    rooms <--> redis[(Redis: live rooms)]
  end
  runs -- gRPC --> theme
  select --> drafts[(R2: drafts)] --> admin
  importer --> bundles[(R2: approved)]
  importer --> pg
```

- **Rooms live in Redis.** Any of the three backend replicas can serve any room, so a deploy or a crashed replica doesn't end a game. A command loads the room, runs one method on it, and saves only if nobody else changed it in between; otherwise it runs again on the newer room.
- **The game rules are plain Java.** They know nothing about Spring, Postgres or WebSockets, and ArchUnit tests fail the build if that changes.
- **One source for the API types.** The backend generates the REST and WebSocket contracts, and the frontend's TypeScript types come from them. Between the backend and the pipeline, it's one `.proto` file.
- **The model looks, the code picks.** Vision models only report where things are. Ordinary, testable Python decides what makes a fair answer.

The reasons and trade-offs are in [docs/architecture.md](docs/architecture.md).

| Module                            | What it does                               | Built with                                            |
| --------------------------------- | ------------------------------------------ | ----------------------------------------------------- |
| [`backend/`](backend)             | Game rules, rooms, levels, the admin pages | Java 25, Spring Boot 4, Hibernate, Flyway, PostgreSQL |
| [`frontend/`](frontend/README.md) | The game in the browser                    | Next.js 16, TypeScript, WebGL2                        |
| [`pipeline/`](pipeline/README.md) | Level generator, as a service and a CLI    | Python 3.14, uv, Pydantic, Typer, gRPC                |
| [`infra/`](infra/README.md)       | Storage for levels and scenes              | Terraform, Cloudflare R2                              |
| [`deploy/`](deploy/README.md)     | Running the game online                    | Kubernetes (k3s), Kustomize, Flux                     |

## Run it locally

You need Docker, JDK 25 and Node 26.

```bash
# once: a new database has no levels, so import the sample one (its answers are outlined: it's only for trying things out).
# For real levels, make some with the pipeline and import ../pipeline/approved instead.
cd backend && ./gradlew bootRun --args="--spring.main.web-application-type=none --catalog.import-from=../contracts/level-bundle/v1/fixtures"

# terminal 1: the backend, with Postgres in Docker
cd backend && ./gradlew bootRun

# terminal 2: the game, on http://localhost:3000
cd frontend
echo "NEXT_PUBLIC_WS_URL=ws://localhost:8080/ws" > .env.local
npm ci && npm run dev
```

## Deploy

The game runs on a single-node Kubernetes cluster (k3s). CI builds and scans an image per module, and Flux applies the plain YAML manifests from `main`. The steps, from an empty server to a working game, are in [deploy/README.md](deploy/README.md).

---

Designed and reviewed by Hari Setiawan.

## License
Source-available under [PolyForm Noncommercial 1.0.0](LICENSE.md). For commercial use, contact me.
