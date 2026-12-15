# Plan: deploy spotsquad on Kubernetes (Phase 1)

> For Claude Code. Put this file at `docs/plans/k8s-deployment.md` and work through it one step at a time, one PR per step.
> Follow `CLAUDE.md` and the conventions in `docs/architecture.md`. **Keep it simple**: if something below seems to need a new tool, chart or abstraction that isn't named here, stop and ask.

## Goal

Get the game as it is on `main` (commit `84217f5`) running on the internet, on a small Kubernetes cluster, with:

- one container image per module, built and **scanned** in CI and pushed to GHCR,
- plain Kubernetes manifests applied with `kubectl apply -k`,
- HTTPS on a real domain.

The architecture doesn't change in this phase. Rooms stay in memory (ADR-1), so the backend runs as **exactly one replica**.

## Decisions this plan follows

Agreed in a design review (Dec 2026). Phase 1 uses only the ones marked ✅. The rest are listed under "Later phases" so nothing here blocks them.

| # | Decision | Phase |
|---|---|---|
| Q1 | Why the infra work: games should survive deploys, and the project should show real infra and distributed-state skills | 2 |
| Q3 | **Three separate Deployments**, one container each (backend, frontend, and later the pipeline). Never several apps in one Pod | ✅ 1 |
| Q4 | The pipeline isn't deployed yet. It gets a Dockerfile now so a Job or service is one manifest away later | ✅ 1 (image only) |
| Q5 | One Redis pod, AOF `everysec`, **no HA** (single point of failure accepted, written in an ADR) | 2 |
| Q14 | *Assumed until confirmed*: **single-node k3s on one VPS** (Hetzner-class, ≥ 4 GB RAM). Postgres runs in the cluster on that node | ✅ 1 |
| Q2, Q10–Q12, Q15–Q17 | Redis for rooms (optimistic concurrency), presence leases + TTL, pub/sub broadcast, Spring Session on Redis | 2 |
| Q6–Q9, Q13, Q18 | Admin UI in a `curation` context, pipeline as a gRPC service (async runs), drafts in R2 | 3 |

## Not in this phase (don't add)

Helm charts of our own, Argo CD/Flux, a service mesh, an HPA, Redis, more than one backend replica, a separate monitoring stack, Terraform for the cluster, sealed/SOPS secrets. Each one is a later decision, not a gap.

---

## Current state (checked on `main`)

| Area | What exists | What's missing for production |
|---|---|---|
| Backend | Spring Boot 4, Java 25, Actuator, Flyway, OTLP tracing | No Dockerfile. No datasource config (dev gets it from `spring-boot-docker-compose`). Dev settings would ship as they are: SQL debug logging, 100% sampling, `metrics` endpoint exposed |
| Frontend | Next.js 16, Node 26 (`.nvmrc`) | No Dockerfile. **`NEXT_PUBLIC_WS_URL` is baked in at build time** (`use-game-socket.ts`), so one image couldn't work in two places. `next.config.ts` rewrites `/api` to `localhost:8080`, which only works in dev |
| Pipeline | Python 3.14, uv, Typer CLI | No Dockerfile |
| Levels | `LevelImportRunner` imports from `r2://…` and exits; scenes go to the public R2 bucket | No way to run it in the cluster. The hand-made level was removed, so **a fresh database has no levels until the import runs** |
| R2 | Terraform buckets + CORS rule driven by `game_origins` | The production origin must be added to `game_origins` |
| CI | Tests for all three modules | No image build, no scanning, no push |
| Deploy | — | No manifests, no deploy doc |

---

## Step 1: Make the apps production-ready (small code and config changes)

### 1a. Frontend: one image that works anywhere
- In `use-game-socket.ts`, use `NEXT_PUBLIC_WS_URL` when it's set (dev keeps working), **otherwise derive the URL from the page's own origin**:
  ```ts
  const base = process.env.NEXT_PUBLIC_WS_URL
    ?? `${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/ws`;
  ```
  In production the Ingress serves the frontend and backend on the same host, so `/ws` and `/api` are same-origin. That also means the session cookie reaches the WebSocket handshake without any CORS.
- In `next.config.ts`, add `output: "standalone"` (small runtime image). Keep the `/api` rewrite for local dev. In the cluster the Ingress sends `/api` to the backend before Next.js sees it.
- Update the comment in `client.ts` ("Next.js rewrites /api") to say it's the dev rewrite or the Ingress.

### 1b. Backend: a `prod` profile
Add `backend/src/main/resources/application-prod.yaml`, turned on with `SPRING_PROFILES_ACTIVE=prod`:
- `logging.level.org.hibernate.SQL: info`
- `management.tracing.sampling.probability: 0.1`
- `management.endpoints.web.exposure.include: health` (drop `metrics`)
- `management.tracing.export.otlp.enabled: false`. There's no collector in the cluster yet. Check the startup logs and make sure nothing tries to connect to `localhost:4318`, metrics export included.
- `server.forward-headers-strategy: framework` (TLS ends at the Ingress)
- `server.servlet.session.cookie.secure: true`

The datasource, allowed origins and R2 settings come **from environment variables**, not from this file: `SPRING_DATASOURCE_URL/USERNAME/PASSWORD`, `GAME_ALLOWED_ORIGINS_0`, `CATALOG_SCENES_STORE`, `CATALOG_SCENES_BASE_URL`, `CLOUDFLARE_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`.

Health probes need no code: Spring Boot enables `/actuator/health/liveness` and `/actuator/health/readiness` automatically on Kubernetes.

**Done when:** `./gradlew test` and the frontend `typecheck/lint/build` still pass, and local dev (README instructions) still works unchanged.

---

## Step 2: Dockerfiles (+ `.dockerignore` in each module)

The same rules apply to all three:
- **Multi-stage**: build in a full image, run in a slim one. No build tools, sources or tests in the runtime image.
- **Official base images, pinned to a major version tag** (for example `eclipse-temurin:25-jre`, `node:26-slim`, `python:3.14-slim`). Check that each tag exists. Don't use `latest`.
- **Run as a non-root user** with a fixed numeric UID (for example 10001), so Kubernetes can enforce `runAsNonRoot`.
- **No secrets** in build args, layers or `ENV`.
- One process per container. No `HEALTHCHECK` (Kubernetes probes do that job).

| Image | Build stage | Runtime stage |
|---|---|---|
| `backend/Dockerfile` | JDK 25, `./gradlew bootJar -x test` (CI already ran the tests) | `eclipse-temurin:25-jre`, copy the jar, `ENTRYPOINT ["java","-jar","/app/app.jar"]`. Use Spring Boot's layered-jar extract if it stays simple; otherwise use the plain jar |
| `frontend/Dockerfile` | Node 26, `npm ci` (runs the contract codegen via `postinstall`), `npm run build`, `NEXT_TELEMETRY_DISABLED=1`, **no** `NEXT_PUBLIC_WS_URL` | Node 26 slim, copy `.next/standalone`, `.next/static`, `public`; `CMD ["node","server.js"]`, port 3000 |
| `pipeline/Dockerfile` | `python:3.14-slim` + uv (copy the binary from the official `ghcr.io/astral-sh/uv` image), `uv sync --locked --no-dev` | Same image, `ENTRYPOINT ["levelgen"]`. Not deployed in Phase 1 |

The frontend build needs `frontend/src/contracts/*.json`, which are committed, so the build context is `frontend/` alone. Check that no Dockerfile needs a context outside its own module. If one does, use the repo root as the context and say why in a comment.

**Done when:** all three images build locally. `docker run` of the backend against a local Postgres starts and answers `/actuator/health`. The frontend container serves the lobby page.

---

## Step 3: CI builds, scans and publishes the images

Add an `images` job to `.github/workflows/ci.yml` (or a new `images.yml`) using a **matrix over `backend`, `frontend`, `pipeline`**:

1. Build the image (Docker Buildx, GitHub Actions cache).
2. **Scan it with Trivy** before pushing:
   - severity `CRITICAL,HIGH`, `ignore-unfixed: true`, **`exit-code: 1`** (a fixable high or critical vulnerability fails the build),
   - also print a table of everything for the log.
3. **Push to GHCR only on `main`**, after the scan passes: `ghcr.io/harisw/spotsquad-<module>:<git-sha>` (and `:main`). Pull requests build and scan but don't push.
4. Add one step that runs `trivy config deploy/k8s` (misconfiguration scan of the manifests from step 4), with the same failure rule.

Rules:
- The job needs `permissions: { contents: read, packages: write }`, set on that job only.
- **Pin every third-party action to a full commit SHA**, with the version in a comment (`uses: aquasecurity/trivy-action@<40-char-sha> # v0.35.x`). This matters here in particular: in March 2026 attackers force-pushed 76 of 77 `trivy-action` tags to credential-stealing code, and pipelines pinned to a SHA weren't affected (GHSA-69fq-xp46-6x23). Look up the SHA on the action's release page. Don't invent one.
- When a finding is a false positive or can't be fixed yet, add it to a `.trivyignore` with a comment and an expiry date. Never turn the gate off.
- The image job runs only after the module's test job succeeds (`needs:`).

**Done when:** a PR shows three image builds with Trivy results, a merge to `main` pushes three tagged images to GHCR, and the packages are visible in the repo.

---

## Step 4: Kubernetes manifests (`deploy/k8s/`, plain YAML + Kustomize)

```
deploy/
  README.md                # the runbook in step 6
  k8s/
    kustomization.yaml     # namespace, the resource list, `images:` with newTag = git sha
    namespace.yaml         # spotsquad
    postgres.yaml          # StatefulSet (1) + headless Service + PVC template
    backend.yaml           # Deployment (1) + Service
    frontend.yaml          # Deployment (1) + Service
    ingress.yaml           # one host, TLS, three paths
    cluster-issuer.yaml    # cert-manager Let's Encrypt (HTTP-01 via Traefik)
    jobs/import-levels.yaml  # NOT in the kustomization; applied by hand (step 6)
```

**Postgres**: `postgres:18`, 1 replica, PVC 5Gi on k3s's default `local-path` storage class, `PGDATA` in a subdirectory of the volume, credentials from the `postgres` Secret, readiness probe `pg_isready`. Backups can wait: every row in Postgres can be rebuilt by re-running the importer from R2, and rooms aren't stored there. Write that reasoning in the README.

**Backend**:
- `replicas: 1` and **`strategy: type: Recreate`**. Rooms are in memory (ADR-1), so two backends at once would split players across two rooms that don't know about each other. Say this in a comment, and that Phase 2 removes it.
- `SPRING_PROFILES_ACTIVE=prod`; non-secret env from a ConfigMap, secrets from the `backend` Secret (`envFrom`).
- `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75`.
- Probes: `startupProbe` (generous, for Flyway and JVM start), `livenessProbe` `/actuator/health/liveness`, `readinessProbe` `/actuator/health/readiness`, port 8080.
- Resources: requests and limits sized for a small VPS (for example requests 250m/512Mi, memory limit 768Mi). Adjust after watching `kubectl top`.

**Frontend**: 1 replica, `RollingUpdate`, port 3000, an HTTP probe on `/`, small resources (for example 100m/128Mi, limit 256Mi).

**Security context for every Pod** (it's also what `trivy config` checks):
`runAsNonRoot: true`, `allowPrivilegeEscalation: false`, `capabilities: drop: [ALL]`, `seccompProfile: RuntimeDefault`, `readOnlyRootFilesystem: true`, with `emptyDir` mounts where the app has to write (`/tmp` for Spring/Tomcat, `.next/cache` for Next.js). If a container really can't run with a read-only root, drop that one setting for that container and explain why in a comment.

**Ingress** (k3s ships Traefik; WebSocket upgrades work without extra config):
- host `<domain>`, TLS from cert-manager,
- `/api` → backend:8080, `/ws` → backend:8080, `/` → frontend:3000.
- **Don't route `/actuator`, `/swagger-ui` or `/v3/api-docs`.** They stay inside the cluster. Check with `curl https://<domain>/actuator/health`: it should get the frontend's 404, not Spring.

**Import Job** (`jobs/import-levels.yaml`): uses the **backend image** with args `--spring.main.web-application-type=none --catalog.import-from=r2://hidden-object-bundles`, plus the same ConfigMap and Secret, `CATALOG_SCENES_STORE=r2`, `CATALOG_SCENES_BASE_URL=<scenes_public_base_url>`. `restartPolicy: Never`, `backoffLimit: 1`, `ttlSecondsAfterFinished: 3600`. The importer is idempotent, so running it again is safe.

**Secrets are never committed.** The manifests only reference Secrets named `postgres` and `backend`. Step 6 creates them by hand.

**Done when:** `kubectl kustomize deploy/k8s` renders without errors, and `trivy config deploy/k8s` has no HIGH/CRITICAL findings.

---

## Step 5: Small infra changes

- `infra/terraform.tfvars`: add `https://<domain>` to `game_origins` so the browser can load scenes from the R2 bucket into WebGL. Apply it.
- No other Terraform in this phase.

---

## Step 6: The runbook (`deploy/README.md`) and the first deploy

Write the runbook as numbered commands with a one-line reason each, in the same style as `infra/README.md`:

1. **Server**: create the VPS, install k3s (one command from k3s docs), copy the kubeconfig to the laptop. Open only ports 22, 80 and 443.
2. **DNS**: an A record for `<domain>` pointing at the VPS. (If it's proxied through Cloudflare, use SSL mode "Full (strict)" and check that WebSockets are on.)
3. **cert-manager**: install it with its official static manifest, then apply `cluster-issuer.yaml`.
4. **Secrets**:
   ```bash
   kubectl create namespace spotsquad
   kubectl -n spotsquad create secret generic postgres \
     --from-literal=POSTGRES_USER=spotsquad --from-literal=POSTGRES_PASSWORD="$(openssl rand -base64 24)" --from-literal=POSTGRES_DB=spotsquad
   kubectl -n spotsquad create secret generic backend \
     --from-literal=SPRING_DATASOURCE_USERNAME=… --from-literal=SPRING_DATASOURCE_PASSWORD=… \
     --from-literal=R2_ACCESS_KEY_ID=… --from-literal=R2_SECRET_ACCESS_KEY=… --from-literal=CLOUDFLARE_ACCOUNT_ID=…
   ```
   If the GHCR packages are private, add an image pull secret, or make the packages public (the repo is public).
5. **Deploy**: set `newTag` in `kustomization.yaml` to the git SHA CI pushed, commit it, then `kubectl apply -k deploy/k8s`.
6. **Import levels**: `kubectl apply -f deploy/k8s/jobs/import-levels.yaml`, then `kubectl -n spotsquad logs job/import-levels -f`. Expect "Imported N levels". Delete the finished Job before applying it again.
7. **Smoke test** (write it as a checklist): the lobby loads over HTTPS; two browsers join the same room; a find shows on both screens; a miss triggers the cooldown; the scene image loads (no CORS error in the console); `/actuator` isn't public; deleting the backend pod (`kubectl delete pod …`) brings back a healthy pod, and the game ending is the known ADR-1 limit.
8. **Rollback**: set `newTag` back to the previous SHA and apply again.

Also add a short "Deploy" section to the root `README.md` that links to `deploy/README.md`.

---

## Step 7: Record the decision

Add **ADR-8 "Deployment: single-node k3s, plain manifests"** to `docs/architecture.md` §4, in the same short style as the others:
- *Context:* the game needs a public home and the project should show real container and Kubernetes work, cheaply.
- *Decision:* one VPS with k3s; three Deployments (one container each); Postgres as a StatefulSet; Kustomize, not Helm; images scanned by Trivy in CI with a fail-on-fixable-high gate; actions pinned by SHA.
- *Trade-off:* one node is a single point of failure (accepted); the backend runs one replica with `Recreate`, so a deploy still ends live games until Phase 2 moves rooms to Redis (superseding ADR-1).

---

## Later phases (context only, don't implement now)

**Phase 2: Redis (supersedes ADR-1).** One Redis StatefulSet with AOF `everysec`, no HA. Spring Session on Redis (Q12). Rooms stored as a `RoomSnapshot` behind a `RoomRepository` port, saved with a version compare-and-set (optimistic concurrency, about 5 retries with jitter, broadcast only after a successful save) (Q10, Q15, Q16). Room TTL plus short-TTL presence keys instead of connection counts (Q2). Cross-pod broadcast via Redis pub/sub with the room version as a sequence number (Q11, not final). Integration test: two `GameService` instances against a Redis Testcontainer (Q17). Then backend `replicas: 2` and `RollingUpdate`.

**Phase 3: Curation.** A `curation` bounded context in the backend, with an admin UI behind Spring Security form login (Q8, Q9). The pipeline becomes a gRPC service with `StartRun` and server-streaming `WatchRun` (Q6). Drafts are stored in R2 under `drafts/` with a lifecycle rule (Q7, Q13). Approving runs `LevelImporter` (no pipeline call). `.proto` files go in `contracts/pipeline/v1` and are checked with `buf` (Q18, ADR-3 update).
