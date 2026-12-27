# Architecture

A co-op hidden-object game for 1–4 players: a Spring Boot backend that owns every rule, and a Next.js client that draws what the server says. Clean Architecture and DDD, used pragmatically: the dependency rule is strict, and anything more is added only when it pays for itself.

## 1. Context map

```
 ┌──────────────┐   playerId, nickname   ┌──────────────────────────────┐   LevelCatalog (port)   ┌────────────────┐
 │   Session    │ ─────────────────────▶ │            Game              │ ◀────────────────────── │    Catalog     │
 │  (generic)   │  HTTP session attrs,   │           (core)             │   implemented by         │  (supporting)  │
 │ who you are  │ read via SessionPlayer │  rooms, rounds, clicks       │   JpaLevelCatalog        │ levels in PG   │
 └──────────────┘                        └──────────────────────────────┘                         └────────────────┘
                                                                                                          ▲
                                         ┌──────────────────────────────┐   LevelImporter,                │
 ┌──────────────┐   gRPC: pipeline.proto │          Curation            │   PublishedLevels               │
 │   Pipeline   │ ◀───────────────────── │        (supporting)          │ ────────────────────────────────┘
 │   (Python)   │   drafts bucket        │  runs, review, approval      │
 └──────────────┘ ─────────────────────▶ └──────────────────────────────┘
```

- **Game** is the core domain: rooms, the host, rounds, finds, misses and cooldowns. It defines the language and owns the `LevelCatalog` port.
- **Catalog** stores levels, hidden objects, regions and localized names in Postgres. It conforms to Game: it implements Game's port and translates rows into Game's `Level`, so Game never sees a table.
- **Curation** decides which generated levels get published: it starts runs, shows drafts to the admin, and approves by calling Catalog's importer. Nothing depends on it, and the game runs without it.
- **Pipeline** is a separate Python service that generates levels. It knows runs and drafts, but nothing of players, publishing or days.
- **Session** answers "who is this player?": a UUID and a nickname kept in the HTTP session. Game's adapters read it with `SessionPlayer.from(attributes)`. That's the whole contract.

## 2. Layers and dependency rules

```
game.domain        pure Java: Room, value objects, sealed results         depends on: JDK only
game.application   GameService (use cases), ports RoomStore, LevelCatalog depends on: domain
game.web, game.ws  REST and WebSocket adapters, the wire protocol         depend on: application, domain, session
game.redis         RedisRoomStore                                         depends on: application, domain
catalog.persistence  JPA entities, repositories, JpaLevelCatalog          depends on: the port + domain types
curation.application  CurationService, DailyRuns, ports Pipeline, Drafts  depends on: Catalog's importer, Difficulty
curation.web, .pipeline, .schedule  pages, gRPC and R2 adapters, the tick  depend on: curation.application
session            SessionController, SessionKeys, SessionPlayer (flat)   depends on: nothing of ours
```

| Rule | Why |
| --- | --- |
| The domain imports only the JDK | The rules can be read and tested with `new`. No framework upgrade can change how a click is judged. |
| The application layer has no web, JPA, transaction or JSON types | A use case says *what* happens. How the request arrived and where data lives are details. |
| Adapters depend inward, never on each other | Any adapter (REST, socket, Postgres) can be replaced without touching the core or a sibling. |
| Catalog sees Game only through the port and domain types | The port is the entire contract between the two contexts. |
| Curation sees Catalog only through `LevelImporter`, `PublishedLevels` and the bundle types | Approving *is* importing. How levels are stored stays Catalog's business. |
| Curation's application layer has no gRPC, AWS or web types | Approval is tested without a pipeline, and the generated classes stay in one mapper. |
| No package cycles | A cycle turns two packages into one unit in disguise. |

`ArchitectureTest` (ArchUnit) fails the build on any violation, one test per rule. The frontend mirrors this in `eslint.config.mjs`: `app/` → `features/` → `shared/`, features don't import each other, and `features/*/model/` is pure TypeScript with no React and no network.

**Visibility is the module boundary.** A class is `public` only when another package needs it. `RedisRoomStore` is package-private: Spring wires it in, and everything else reaches the rooms through the `RoomStore` port.

## 3. The aggregate and its boundary

`Room` is the aggregate root, and `RoomStore.update` is its consistency boundary ([ADR-16](#4-decisions)). Every state change (join, leave, start, click, hint, give up, time up) is one method call on `Room`. `update` loads the room from Redis, runs that call on its own copy, and saves it only if nobody saved a newer version in between; otherwise it runs the call again on the newer room. That is what guarantees, across threads and replicas:

- **one credit per object**: when four players click the same object at the same instant, exactly one `Found` is returned (`RedisRoomStoreTest`, with two stores on one Redis),
- the cooldown after a miss, the host being the earliest-joined player still online, and legal `LOBBY → PLAYING → FINISHED` transitions.

**Decide inside the update, do I/O outside it.** `GameService.start` checks the host cheaply first, so non-hosts cause no database work. It then loads a level **outside any update**, and `Room.start` re-checks the host inside one, because the host may have left during the query. Broadcasting also happens after the method returns, so a slow socket never holds up a room. Because of that, two events decided in order A then B can be sent as B then A. That's acceptable for this game; per-room sequence numbers are the fix if it ever matters.

**The command may run more than once**, so it must be a plain call on `Room`, with no I/O and no side effects outside it.

`Room` has no lock, because no two threads ever share one. Each room has its own version, so rooms never contend with each other, and with nothing to hold, the design can't deadlock.

**Observability is measured at the boundaries, never inside the domain.** Spans come from Micrometer Observation and are exported over OTLP: `game.command` in `GameSocketHandler`, which knows the message type; `game.room.click` in `GameService`, whose span includes loading, saving and any retries, so contention shows up as a longer span; `game.broadcast` in `RoomConnections`; and `@Observed` on `JpaLevelCatalog`. `Room` stays plain Java.

## 4. Decisions

**ADR-1: Rooms live in memory.** *Superseded by ADR-16.* *Context:* a room lasts minutes, and every click reads and writes it. *Decision:* a `ConcurrentHashMap` in `RoomRegistry`, swept every minute for abandoned rooms. *Trade-off:* one instance only, and a restart ends every game. To scale, route each room to one node (sticky routing by code) or move rooms to Redis with pub/sub. That second implementation is the day `RoomRegistry` gets an interface, and not before.

**ADR-2: Levels come through a `LevelCatalog` port.** *Context:* the core needs levels; Postgres is a detail. *Decision:* the one interface in the core, implemented by `JpaLevelCatalog`. *Trade-off:* one extra type. In return, `GameServiceTest` runs with a fake in milliseconds, with no Spring and no Docker. `GameService` stays concrete because it has exactly one implementation.

**ADR-3: The backend is the single source of the browser's contracts.** *Context:* hand-written TypeScript drifts from Java silently. *Decision:* springdoc writes OpenAPI and victools writes JSON Schema into `frontend/src/contracts/`; the `.json` is committed and the `.d.ts` is generated. `OpenApiContractTest` and `ProtocolSchemaTest` fail when the committed contract is stale, and the browser validates every frame with ajv against the same schema. *Trade-off:* a generation step, and the generator's annotations (`@Nullable`, `@Schema`) become part of the API. *Update:* a contract between our own services is written by hand, as a `.proto` file in `contracts/`, and both sides generate their code from it. Neither side owns it, and CI checks it with buf for breaking changes.

**ADR-4: WebSocket, not SSE.** *Context:* players send clicks continuously, and the server pushes events to every player in a room. *Decision:* one WebSocket per player. *Trade-off:* SSE plus POST would be simpler to proxy, but it splits one conversation into two channels with no ordering between them. A socket also needs explicit back-pressure (`ConcurrentWebSocketSessionDecorator`) and an origin check (`setAllowedOrigins`).

**ADR-5: Sessions without authentication.** *Context:* a casual game; a nickname is enough. *Decision:* `POST /api/session` puts a random UUID and the nickname in the HTTP session (rotating the session id), and the handshake interceptor copies them to the socket. *Trade-off:* no accounts and no persistence across browsers. The server still never trusts a player id sent by the client.

**ADR-6: Open Session in View is off.** *Context:* OSIV keeps the persistence context open while the response is written, which hides lazy loading in controllers. *Decision:* `spring.jpa.open-in-view: false`. `JpaLevelCatalog` loads everything inside one read-only transaction with an entity graph, and returns domain records. *Trade-off:* each query has to be planned, and you get `LazyInitializationException` instead of silent N+1 queries, which is the point.

**ADR-7: Virtual threads.** *Context:* request handling is I/O-bound (Postgres, sockets). *Decision:* `spring.threads.virtual.enabled: true`. *Trade-off:* no gain for CPU-bound work.

**ADR-8: The server keeps the time, with one sweep.** *Context:* a time attack must end for everyone at once, and browsers' clocks can't be trusted. *Decision:* `Room` stores the deadline and refuses clicks from that moment on. `RoundTimer` sweeps all rooms twice a second, ends the expired rounds and broadcasts the result. Messages carry the time *left*, so the browser only counts down. *Trade-off:* the announcement can come up to half a second late, or later if a slow socket holds up the sweep. In return there is no timer per round to cancel or to fire into the next one.

**ADR-9: Answers leave the server only with a result.** *Context:* after giving up or running out of time, players want to see what was left. *Decision:* `RoundResult` holds the unfound objects and is created only when a round ends, and the snapshot carries it, so a reload still shows them. *Trade-off:* none during play: `LevelDto` still has no regions. A hint names an unfound object and the sixteenth of the picture its centre is in, never its region.

**ADR-10: Deployment on single-node k3s, with plain manifests.** *Context:* the game needs a public home, and the project should show real container and Kubernetes work, cheaply. *Decision:* one server with k3s. Three Deployments with one container each (the backend, the frontend and, later, the pipeline), and Postgres as a StatefulSet. Kustomize, not Helm. CI scans every image with Trivy and fails on a fixable high or critical vulnerability, and third-party actions are pinned to a commit. CI tests and builds only the modules that changed, and its deploy job gives a new tag only to those. *Amended by ADR-16:* still one server, but the backend runs three replicas on it with rolling updates, and Flux applies `deploy/k8s` from `main`, so a deploy is a commit and nobody runs `kubectl apply`. Every action, GitHub's own too, is pinned to a commit, and Semgrep's OWASP Top 10 rules run on every push. *Trade-off:* the server is still a single point of failure. A crash or reboot stops the game for as long as the server takes to come back; ADR-16 says what survives it.

**ADR-11: Curation in Spring, generation in a Python service.** *Context:* publishing a level took a laptop, two command lines and an import job. *Decision:* the pipeline runs as a gRPC service. A run takes minutes, so `StartRun` returns at once and `WatchRun` streams its progress. The caller chooses the run's id, so a repeated start returns the same run. Drafts and `run.json` live in their own bucket, which makes the pipeline stateless apart from the run in progress; Spring approves by importing and deletes the draft last. *Trade-off:* one run at a time, because the models' quotas are the limit, not the CPU. Up to ten runs wait in a queue, which is nothing more than the runs in the bucket that say `QUEUED`: a restarted pipeline reads them back, so it needs no broker. A run cut off by a crash fails instead, and starting the same id continues it. What became of a draft is worked out from where its files are, so there's no status table to get out of step, but also no history of who rejected what.

**ADR-12: The admin logs in with a password and a passkey.** *Context:* the admin pages are on the public internet and can publish images and spend quota. *Decision:* Spring Security's own multi-factor support, with one admin from the environment. Both factors are needed for every page. Only a password is needed to enrol the first passkey, and only while there is none. Not TOTP: it needs another library and a code can be phished, while a passkey is bound to the domain. *Trade-off:* between setting the password and enrolling, the password alone is enough, so enrol right away. Losing every passkey means deleting their rows in Postgres; hence two passkeys.

**ADR-13: A daily puzzle is a decision of the catalog.** *Context:* each day needs its own level, and a bad one can't be taken back from the players. *Decision:* `levels.featured_on`, unique, set on approval. It isn't in the bundle, because a level doesn't know its day. The room offers the newest puzzle first and then a calendar of seven days, and a daily joins the random pool after that. An hourly check starts a run for each of the next three days that lacks one. Nothing is approved automatically. *Trade-off:* someone has to look at least every three days; otherwise the room offers the newest puzzle it has, and the admin page shows a warning. The date lives only in Postgres, so a rebuilt database loses it. Which puzzles were played is kept in the host's browser, because there are no accounts: a guest's browser doesn't know.

**ADR-14: The model gateway is an adapter.** *Context:* free quotas run out in the middle of a run. *Decision:* `models.yaml` lists the models per capability, and `FallbackDetector` and `FallbackImageGenerator` try them in order. It's our own code, not a library or a proxy: the ports already existed, and the rule fits on one page. It falls back on availability (quota or credits used up, 5xx), never on the quality of an answer: that is the selection's job. The format of the boxes is set per model, because models disagree on it. *Trade-off:* cooldowns live in memory, so a restart may try an exhausted model once more.

**ADR-15: A style belongs to the pipeline, not to the level.** *Context:* scenes should come in different looks. *Decision:* `pipeline/styles.yaml` lists them, apart from the themes, so every theme works in every style. The pipeline picks the random one, because it owns the list; Spring only passes a choice on. The gRPC contract gained fields, and the bundle contract didn't change: players never see a style's name, and the full prompt is in the provenance anyway. *Trade-off:* the catalog can't be searched by style.

## 5. Patterns, and where they live

Paths are relative to `backend/src/main/java/com/hiddenobject/` and `frontend/src/`.

| Pattern | Where | Why it's there |
| --- | --- | --- |
| Dependency injection / IoC | Every bean's constructor; `Clock` in `game/domain/Room` | Swap real for fake in tests without changing code |
| Port and adapter | `game/application/LevelCatalog` ← `catalog/persistence/JpaLevelCatalog`; `curation/application/Pipeline` ← `curation/pipeline/GrpcPipeline` | The core names what it needs; infrastructure supplies it |
| Application service | `game/application/GameService`, `curation/application/CurationService` | Use cases in one place; adapters only translate |
| Static factory method | `Region.of(shape, …)` in `game/domain/Region` | One named place to build the right subtype |
| Result type (sealed) | `game/domain/ClickOutcome`, `JoinResult`, `StartResult`, `GiveUpResult` | Expected outcomes are values; the compiler checks every case is handled |
| Optimistic locking | `game/redis/RedisRoomStore.update` | A version check protects the room without holding a lock |
| Repository | `catalog/persistence/LevelRepository` | Collection-like access; Spring Data writes the queries |
| Data Mapper | `catalog/persistence/JpaLevelCatalog.toDomain` | The domain never sees Hibernate |
| DTO | `game/web/RoomController.RoomCreated`, `game/ws/protocol/ServerMessage` | The wire format can change separately from the domain |
| Proxy | `@Transactional` on `JpaLevelCatalog` | Behaviour added around calls, which is why self-invocation fails |
| Template Method | `game/ws/GameSocketHandler` extends `TextWebSocketHandler` | The framework owns the loop; you fill in steps |
| Decorator | `ConcurrentWebSocketSessionDecorator` in `game/ws/RoomConnections` | Same interface, plus safe concurrent sending |
| Observer | `RoomConnections.broadcast` | Every connection in the room is notified |
| Command | `game/ws/protocol/ClientMessage` | Small immutable requests, dispatched by one `switch` |
| State machine | `game/domain/RoomState`, transitions in `Room` | Illegal transitions are refused in one place |
| Snapshot + events | `ServerMessage.Snapshot` + deltas; `features/game/model/state.ts` reducer | Reconnecting is just "apply the snapshot" |

Not used on purpose: Strategy, Builder, abstract factories, CQRS, an event bus, mappers for their own sake. Nothing needed them.

**ADR-16: Rooms and sessions live in Redis.** *Context:* with rooms in one JVM (ADR-1) there was one backend, and every deploy or crash ended every game. *Decision:* one Redis, which three backend replicas share. A room is a hash: its version and a JSON snapshot of the aggregate. `RoomStore.update` loads it, runs one `Room` method, and saves with a compare-and-set in a Lua script, retrying on a conflict; each command works on its own copy, so `Room` needs no lock. A room expires two minutes after its last player disconnects, so there is no sweep, and a socket for an expired room gets 4404. Timed rounds sit in a sorted set by deadline. Broadcasts go to one pub/sub channel, and each replica sends them on to its own sockets. Each replica records its sockets and keeps a heartbeat; when one dies without leaving, another leaves for its players. A replica wrongly taken for dead closes its sockets, and the browsers join again. HTTP sessions move to Spring Session on the same Redis, under the same `JSESSIONID` cookie. The browser reconnects after a drop that isn't one of the room's 44xx codes, and keeps trying for five minutes; the server pings every socket every 5 s, so a browser also notices a server that vanished without closing anything. Redis writes an append-only file to its volume, so after a crash or reboot the rooms are still there and the players rejoin them. Everything stays on one server: automatic failover needs a majority of three machines (k3s's embedded etcd, Redis Sentinel and the Postgres operator all vote), and two would only bring split brain. Three servers is the path if outages ever matter more than their cost. *Trade-off:* every command is now a few round trips to Redis inside the cluster. [Measured in production](../loadtest/README.md) on 2026-12-22, that is cheap in latency (at about 875 rooms at once, a click took 8 ms at the median and 55 ms at p99) and dear in CPU: roughly 3 to 6 times more per room than with rooms in memory. Memory ran out first, though: a run aimed at 2,000 rooms got all three replicas OOM-killed. Pub/sub is fire-and-forget: an event published while a replica is reconnecting to Redis never reaches that replica's players, and their screen stays behind until the next snapshot (a reload or a reconnect). Per-room sequence numbers are the fix if that ever shows up. Events from two replicas can arrive out of order, so the browser ignores a find after the round is over. The level pipeline needs none of this: its runs are already idempotent and its progress is a stream per request.
