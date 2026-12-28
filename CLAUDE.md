# spotsquad: instructions for Claude

A co-op hidden-object game for 1–4 players. Keep it simple, readable and easy to explain.

- **backend/**: Java 25, Spring Boot 4 (Spring Framework 7, Jackson 3), Hibernate, Flyway, PostgreSQL, WebSocket, Gradle (Kotlin DSL). Base package `com.hiddenobject`.
- **frontend/**: Next.js 16 (App Router), TypeScript (strict), WebGL2. No UI library.
- **pipeline/**: Python 3.14 service and CLI that generate levels. It has its own `pipeline/CLAUDE.md`.
- **infra/**: Terraform for the Cloudflare R2 buckets.
- **deploy/**: plain Kubernetes manifests (Kustomize), the Flux Kustomization that applies them from `main`, and the runbook. Never `kubectl apply` or run `flux` against a real cluster, and never push: a commit on `main` is a deploy.
- **contracts/**: what the pipeline and the backend share: the level bundle format and the gRPC service (`pipeline.proto`).
- **docs/architecture.md**: the design, the dependency rules and the decision records. Read it before changing structure.

Shell commands must work in Git Bash on Windows.

## Commands

The backend tests use Testcontainers, so Docker must be running.

```bash
# backend (from backend/)
./gradlew test                  # all tests, including the architecture and contract tests
./gradlew generateContracts     # after changing a REST DTO or a WebSocket message; writes JSON into frontend/src/contracts

# frontend (from frontend/)
npm run gen:contracts           # JSON contracts -> .d.ts types
npm run typecheck
npm run lint
npm run build

# infra (from infra/): never `apply`, and never `plan` against a real account
terraform fmt -check
terraform init -backend=false && terraform validate

# deploy (from the repo root)
kubectl kustomize deploy/k8s
```

A change is done when the checks for every module it touches pass.

## Domain language

Room, host, player, round, level, difficulty, mode (cozy, time attack), hidden object, region, find, miss, cooldown, hint, solo, meaning, report, give up, unfound. Use these exact words in code and commits. A *miss* is a wrong click; an object nobody found is *unfound*.

- **Bounded contexts:** Game (core: rooms, rounds, clicks), Catalog (levels, objects and localized names in Postgres), Session (who the player is), Curation (runs, drafts, review, approval).
- **Aggregate:** `Room` is the root, and everything that changes room state is one of its methods, run through `RoomStore.update`. That is the consistency boundary: it saves only if nobody saved the room meanwhile, and otherwise runs the method again. `Room` itself has no lock.
- **Value objects** are records that validate themselves in their constructors.
- **Expected outcomes are sealed result types** (`JoinResult`, `StartResult`, `ClickOutcome`, `HintResult`, `GiveUpResult`, `DisconnectResult`). Exceptions are only for bugs and broken infrastructure.

## Dependency rules

`ArchitectureTest` enforces the backend rules, and `eslint.config.mjs` the frontend ones. Don't weaken a rule to make a change pass.

Backend:

1. `game.domain` imports only the JDK.
2. `game.application` may use Spring stereotypes, but no web, WebSocket, JPA, transaction or Jackson types.
3. Adapters (`game.web`, `game.ws`, `catalog.*`, `session`) depend inward. Nothing depends on an adapter, and adapters don't call each other, except that the game adapters read the session through `SessionPlayer`.
4. `catalog` sees `game` only through the `LevelCatalog` port and the domain types. `game` never imports `catalog`.
5. `curation` sees `catalog` only through `LevelImporter`, `PublishedLevels` and the bundle types, and `game` only through `Difficulty`. Nothing imports `curation`, and `curation.application` has no gRPC, AWS or web types.
6. No package cycles.

Decide inside `RoomStore.update`, and do I/O outside it. Micrometer stays at the boundaries, never in the domain.

Frontend:

- `app` → `features` → `shared`, never the other way round. Features never import each other.
- `features/*/model/` is pure TypeScript: no React, no Next.js, no network. `connection/` is the only network code in a feature, and `scene/` the only WebGL.
- `src/contracts/` is generated from the backend. Never edit it by hand.

## Code style

- Follow the dependency rules strictly, and add ceremony only when it buys something. No speculative interfaces (extract one when a second implementation exists), no Lombok or MapStruct, no CQRS, no event bus.
- **Java:**
  - Records for data, sealed interfaces for alternatives, and pattern-matching `switch` with no `default`.
  - Constructor injection, `final` fields, and a `Clock` instead of `Instant.now()`.
  - JSpecify `@Nullable` wherever null is allowed. `public` only when another package needs the class.
  - Never edit a Flyway migration that's already applied. Add a new one.
- **TypeScript:** `strict`, no `any`, discriminated unions with a `never` exhaustiveness check. The reducer stays pure, and WebGL stays outside React.
- Names say intent. Comments say **why**, not **what**. Extract on the third real repetition. A 40-line method that reads top to bottom beats five 8-line methods you have to chase.

## Commit rules

- Conventional Commits, scoped by module: `game`, `catalog`, `session`, `contracts`, `backend`, `frontend`, `pipeline`, `infra`, `docs`.
- A 2–6 line body that explains **why**.
- Keep the `Co-Authored-By` trailer on every commit Claude co-writes.
- Never push, never amend or rebase existing commits, never use `--no-verify`. Use `git mv` for moves.
- Never commit generated `.d.ts` files, `node_modules/`, `build/`, `.next/`, `.idea/`, `.env*` (except `.env.example`) or credentials. **Do** commit the generated contract `.json` files: they're the contract.

## When to stop and ask

- A check fails and you can't fix it after two honest attempts.
- A change would alter game behavior, the wire protocol, the bundle contract or the database schema beyond what was asked.
- Anything needs credentials, paid services, or deleting files outside the repo.
