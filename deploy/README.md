# deploy: the game on one Kubernetes server

| What runs | How |
| --- | --- |
| `frontend`, `backend` | One Deployment each, from the images CI pushes to GHCR. Three backend replicas. |
| `redis` | A StatefulSet with a 1 GB volume: the rooms, the players' sessions and the rooms' broadcasts ([ADR-16](../docs/architecture.md#4-decisions)). |
| `pipeline` | The level generator as a gRPC service, for the backend only (a NetworkPolicy sees to it). |
| `postgres` | A StatefulSet with a 5 GB volume on the server's disk. |
| Ingress | k3s's Traefik. `/api`, `/ws` and the admin pages go to the backend, everything else to the frontend. |
| `import-levels` | A Job started by hand: copies every approved level from R2 into a new Postgres. |
| Flux | Applies `deploy/k8s` from `main`. CI commits the new image tags there; nobody runs `kubectl apply`. |

**There are no Postgres backups, on purpose.** Every level can be rebuilt by running the importer again, and rooms
aren't stored there at all. Only two things would be lost: which day each level was the puzzle of, and the admin's
passkeys, which are quick to enrol again.

**Redis has no backups either.** It keeps an append-only file on its volume, so a restart loses at most a second of
moves. Losing the volume ends the live games and logs everyone out, and nothing else.

**A deploy doesn't end live games.** The backend replicas are replaced one at a time. A stopping one closes its
sockets with code 1012, and those browsers reconnect to the others within a second or two.

**A server crash stops the game until the server is back**, then it carries on: Redis and Postgres keep their data on
disk, the rooms are still there, and browsers keep trying to rejoin for five minutes. See
[After a crash](#after-a-crash).

You need a domain, a server with at least 8 GB of RAM (the one in use has 6 cores and 12 GB), `kubectl` (1.27 or
newer), the
[`flux` CLI](https://fluxcd.io/flux/installation/#install-the-flux-cli), a GitHub token that can write to this
repository, and the R2 buckets from [`infra/`](../infra/README.md). Run the commands in Git Bash from the repo root,
unless a step says otherwise.

## First deploy

1. **Set your own values**, then commit them. The manifests ship with placeholders:
   ```bash
   DOMAIN=play.your-domain.com
   SCENES_URL="$(terraform -chdir=infra output -raw scenes_public_base_url)"
   sed -i "s/spotsquad\.example\.com/$DOMAIN/" deploy/k8s/ingress.yaml deploy/k8s/backend.yaml
   sed -i "s#https://set-me\.r2\.dev#$SCENES_URL#" deploy/k8s/backend.yaml
   git diff deploy/k8s    # the domain in three places, the scenes URL in one; CURATION_ADMIN_RP_ID and _ORIGIN follow the domain
   ```
2. **Let the new origin load scenes.** Without this, the browser refuses to draw them. In
   `infra/terraform.tfvars`, set `game_origins = ["http://localhost:3000", "https://<domain>"]`, then:
   ```bash
   cd infra
   terraform plan     # read it: one CORS rule changes, nothing else
   terraform apply
   cd ..
   ```
3. **Create the server and install k3s.** In the provider's firewall, open only ports 22, 80 and 443.
   ```bash
   ssh root@<server-ip> 'curl -sfL https://get.k3s.io | sh -'
   mkdir -p ~/.kube && scp root@<server-ip>:/etc/rancher/k3s/k3s.yaml ~/.kube/spotsquad.yaml
   ```
   That file gives full control of the cluster: never commit it. The Kubernetes port (6443) stays closed, so
   reach it through SSH. Keep this running in a second terminal whenever you use `kubectl`:
   ```bash
   ssh -N -L 6443:127.0.0.1:6443 root@<server-ip>
   ```
   Then, in the first one:
   ```bash
   export KUBECONFIG=~/.kube/spotsquad.yaml
   kubectl get nodes    # one node, Ready
   ```
4. **Point the domain at the server**: an A record for `<domain>` with the server's IP. On Cloudflare, leave it
   on "DNS only" until the certificate in step 8 is ready. If you turn the proxy on after that, use SSL mode
   "Full (strict)" and check that WebSockets are on.
5. **Install cert-manager**, which gets the HTTPS certificate and renews it:
   ```bash
   kubectl apply -f https://github.com/cert-manager/cert-manager/releases/download/v1.21.3/cert-manager.yaml
   kubectl -n cert-manager wait --for=condition=Available deployment --all --timeout=180s
   kubectl apply -f deploy/k8s/cluster-issuer.yaml
   ```
6. **Create the secrets.** They exist only in the cluster, never in Git. `read -rs` keeps the typed ones out of
   your shell history.
   ```bash
   kubectl apply -f deploy/k8s/namespace.yaml
   DB_PASSWORD="$(openssl rand -base64 24)"
   read -rp  "Cloudflare account id: " CLOUDFLARE_ACCOUNT_ID
   read -rsp "R2 access key id: " R2_ACCESS_KEY_ID; echo
   read -rsp "R2 secret access key: " R2_SECRET_ACCESS_KEY; echo
   kubectl -n spotsquad create secret generic postgres \
     --from-literal=POSTGRES_USER=spotsquad \
     --from-literal=POSTGRES_PASSWORD="$DB_PASSWORD" \
     --from-literal=POSTGRES_DB=spotsquad
   kubectl -n spotsquad create secret generic backend \
     --from-literal=SPRING_DATASOURCE_USERNAME=spotsquad \
     --from-literal=SPRING_DATASOURCE_PASSWORD="$DB_PASSWORD" \
     --from-literal=CLOUDFLARE_ACCOUNT_ID="$CLOUDFLARE_ACCOUNT_ID" \
     --from-literal=R2_ACCESS_KEY_ID="$R2_ACCESS_KEY_ID" \
     --from-literal=R2_SECRET_ACCESS_KEY="$R2_SECRET_ACCESS_KEY"
   ```
   For the admin pages, add the two values from [The admin login](#the-admin-login). Without them, nobody can log in.

   The pipeline has its own keys ([what they are](../pipeline/.env.example)):
   ```bash
   read -rsp "OpenRouter API key: " OPENROUTER_API_KEY; echo
   read -rsp "Cloudflare Workers AI token: " CLOUDFLARE_API_TOKEN; echo
   kubectl -n spotsquad create secret generic pipeline \
     --from-literal=OPENROUTER_API_KEY="$OPENROUTER_API_KEY" \
     --from-literal=CLOUDFLARE_API_TOKEN="$CLOUDFLARE_API_TOKEN" \
     --from-literal=CLOUDFLARE_ACCOUNT_ID="$CLOUDFLARE_ACCOUNT_ID" \
     --from-literal=R2_ACCESS_KEY_ID="$R2_ACCESS_KEY_ID" \
     --from-literal=R2_SECRET_ACCESS_KEY="$R2_SECRET_ACCESS_KEY"
   ```
   For traces, add the values from [Traces in Grafana Cloud](#traces-in-grafana-cloud). Everything works without them.
   Postgres reads its password only when its volume is empty. Changing the secret later doesn't change it.
7. **Make the images public**, so the cluster can pull them. GHCR packages start out private. For
   `spotsquad-backend`, `spotsquad-frontend` and `spotsquad-pipeline`: GitHub > your profile > Packages > the package > Package
   settings > Change visibility.
8. **Install Flux**, which deploys `deploy/k8s` and keeps it in step with `main`. Bootstrap commits its own
   manifests to `deploy/flux/flux-system/`, next to [`spotsquad.yaml`](flux/spotsquad.yaml):
   ```bash
   read -rsp "GitHub token (repo scope): " GITHUB_TOKEN; echo; export GITHUB_TOKEN
   flux bootstrap github --owner=harisw --repository=spotsquad --branch=main --path=deploy/flux --personal
   flux get kustomizations --watch    # spotsquad turns Ready; the first time, the backend restarts until Postgres is up
   ```
   Then wait for the certificate, which takes a minute or two:
   ```bash
   kubectl -n spotsquad get certificate    # READY turns True
   ```
9. **Import the levels**: follow [Import levels](#import-levels). A new database has none.
10. Go through the [smoke test](#smoke-test).

## Deploy a version

Merge to `main`. Once CI is green, its `deploy` job commits `chore(infra): deploy <sha>`, with the new image tags in
[`kustomization.yaml`](k8s/kustomization.yaml), and Flux applies it within a minute. To watch it:

```bash
flux get kustomizations --watch
kubectl -n spotsquad rollout status deployment/backend
```

A module whose code didn't change keeps its image and isn't restarted. A change to the manifests themselves is
applied as soon as it is on `main`, without waiting for CI.

If only the ConfigMap changed, the backend doesn't notice: `kubectl -n spotsquad rollout restart deployment/backend`.
That replaces the replicas one at a time too.

**Roll back** with `git revert <the deploy commit>` on `main`, pushed like any change. Flux applies the old tags.
Flyway doesn't undo migrations, so first check that the old version can live with the schema of the new one.

**Don't change the cluster by hand.** Flux puts back whatever differs from `main` within ten minutes. To stop it
for a while, `flux suspend kustomization spotsquad`, and `flux resume kustomization spotsquad` after.

**What CI builds:** only the modules that changed since the last green run on `main`
([`changed-modules.sh`](../.github/changed-modules.sh)). The other images get the new commit's tag without a
rebuild, so every green commit has all of them. The price is that a module nobody touches doesn't pick up
security fixes from its base image. A change under `.github/` rebuilds everything, but the deploy job still skips a
module whose own code is the same.

If `main` is protected, let GitHub Actions push to it (a bypass for the `github-actions` app), or the deploy job fails.

## After a crash

Kubernetes restarts a crashed pod, and systemd restarts k3s. These cover the server itself:

1. **Let the provider restart it.** In the VPS settings, turn on automatic recovery or restart after a host failure,
   if the provider has it, and check that k3s starts at boot: `ssh root@<server-ip> systemctl is-enabled k3s`.
2. **Get told when it is down.** An external uptime monitor (any free one) on `https://<domain>/` every minute, with
   an alert to your phone. Kubernetes can't tell you its own server is gone.
3. **Keep snapshots.** Turn on the provider's automatic backups or snapshots for the server. Redis's append-only file
   and the Postgres volume survive a crash, not a lost disk.

After a crash, check:
```bash
kubectl get nodes                        # Ready again
kubectl -n spotsquad get pods            # all Running; RESTARTS went up by one
flux get kustomizations                  # spotsquad Ready
```
Players who kept the page open rejoin their room by themselves within five minutes of the server going down; after
that they see "Reload to rejoin". The rooms stay in Redis either way, until two minutes after their last player left.

**More servers?** Two don't help: automatic failover needs a majority of three, for k3s's etcd, Redis Sentinel and
the Postgres operator alike. See ADR-16 in [`docs/architecture.md`](../docs/architecture.md#4-decisions).

## Import levels

Run it after the first deploy, and after approving levels on the command line. Levels approved on `/admin` are already
in the game. Running it again is safe, but it doesn't know which day a level was the puzzle of: that is only in Postgres.

```bash
kubectl -n spotsquad delete job import-levels --ignore-not-found    # a Job can't be changed, only replaced
kubectl apply -f deploy/k8s/jobs/import-levels.yaml
kubectl -n spotsquad logs job/import-levels -f                      # expect "Imported N levels"
```

If `logs` says the container is still being created, run it again.

## The admin login

`https://<domain>/admin` asks for a password and a passkey. There is one admin.

1. Choose a long password and put its bcrypt hash in the `backend` Secret. The restart replaces the replicas one
   at a time.
   ```bash
   read -rp "Admin username: " ADMIN_USERNAME
   read -rsp "Password: " ADMIN_PASSWORD; echo
   ADMIN_PASSWORD_HASH="$(printf '%s' "$ADMIN_PASSWORD" | docker run --rm -i httpd:2.4-alpine htpasswd -niBC 12 "" | tr -d ':\r\n')"
   kubectl -n spotsquad patch secret backend --type=merge --patch-file=/dev/stdin <<EOF
   {"stringData": {"ADMIN_USERNAME": "$ADMIN_USERNAME", "ADMIN_PASSWORD_HASH": "$ADMIN_PASSWORD_HASH"}}
   EOF
   kubectl -n spotsquad rollout restart deployment/backend
   ```
2. **Enrol a passkey at once.** Log in with the password: you land on the passkey page. Until the first passkey exists,
   the password alone is enough to enrol one.
3. Open `/admin`, sign in with the passkey, and follow "Passkeys" to **enrol a second one on another device** (a phone
   and a laptop). From now on that takes both factors.

**Lost every passkey?** Delete them, then start again at step 2, straight away:

```bash
kubectl -n spotsquad exec -it postgres-0 -- sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "delete from user_credentials"'
```

Passkeys belong to the domain (`CURATION_ADMIN_RP_ID` in [`backend.yaml`](k8s/backend.yaml)): after moving to another
one, enrol again. `/login` allows about 20 requests a minute.

## Traces in Grafana Cloud

The backend and the pipeline send their traces to [Grafana Cloud](https://grafana.com/products/cloud/) (the free plan is enough): 10% of
what players do, and every curation run. Without these values it sends nothing.

1. Create a free stack. On its page in the Grafana Cloud portal, open **OpenTelemetry > Configure** and generate a
   token. Note the **endpoint** (`https://otlp-gateway-<zone>.grafana.net/otlp`), the **instance ID** and the **token**.
2. Add them to both Secrets and restart both:
   ```bash
   read -rp  "OTLP endpoint (ends in /otlp): " OTLP_ENDPOINT
   read -rp  "Instance ID: " OTLP_INSTANCE
   read -rsp "Token: " OTLP_TOKEN; echo
   OTLP_AUTH="Basic $(printf '%s' "$OTLP_INSTANCE:$OTLP_TOKEN" | base64 -w0)"
   kubectl -n spotsquad patch secret backend --type=merge --patch-file=/dev/stdin <<EOF
   {"stringData": {
     "MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT": "$OTLP_ENDPOINT/v1/traces",
     "MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_HEADERS_AUTHORIZATION": "$OTLP_AUTH"
   }}
   EOF
   kubectl -n spotsquad patch secret pipeline --type=merge --patch-file=/dev/stdin <<EOF
   {"stringData": {
     "OTEL_EXPORTER_OTLP_ENDPOINT": "$OTLP_ENDPOINT",
     "OTEL_EXPORTER_OTLP_HEADERS": "Authorization=${OTLP_AUTH/ /%20}"
   }}
   EOF
   kubectl -n spotsquad rollout restart deployment/backend deployment/pipeline
   ```
3. Play a round, then look in Grafana under **Explore > Tempo** for the service `backend`. With 10% sampling it can
   take a few clicks.
4. For the "Open trace" link on a run's page, copy the address of any trace in Explore into `CURATION_TRACE_URL` in
   [`backend.yaml`](k8s/backend.yaml), with `{traceId}` in place of the trace's id.

## Logs in Grafana Cloud

[`alloy.yaml`](k8s/alloy.yaml) sends every pod's log to Loki, in the same Grafana Cloud stack. Create its Secret **before**
the manifest reaches `main`: without it the pod can't start, and Flux reports the deploy as failed. The values are on the
stack's page in the Grafana Cloud portal, under **Loki > Details**. The token needs the `logs:write` scope.

```bash
read -rp  "Loki URL (ends in /loki/api/v1/push): " LOKI_URL
read -rp  "Loki user (a number): " LOKI_USER
read -rsp "Token: " LOKI_TOKEN; echo
kubectl -n spotsquad create secret generic grafana-logs \
  --from-literal=LOKI_URL="$LOKI_URL" \
  --from-literal=LOKI_USER="$LOKI_USER" \
  --from-literal=LOKI_TOKEN="$LOKI_TOKEN"
```

Look in **Explore > Loki**: `{app="pipeline"} | json | event="level.failed"`. The line's `trace_id` (`traceId` in the
backend's lines) is its trace in Tempo.

Alloy may use 0.1 core and 128 Mi at most. In a local test it took about 0.015 core and 70 Mi while the pods were quiet. In a
burst it falls behind and catches up. Its volume holds how far it has read, so a restart doesn't send lines twice.

## Call the pipeline by hand

Only pods labelled `app: backend` get through. The contract isn't served, so `grpcurl` needs the file. This starts a
pod with that label, lists the themes and removes the pod:

```bash
kubectl -n spotsquad run grpcurl --labels=app=backend --image=fullstorydev/grpcurl:v1.9.3-alpine --command -- sleep 600
kubectl -n spotsquad wait --for=condition=Ready pod/grpcurl
MSYS_NO_PATHCONV=1 kubectl -n spotsquad exec -i grpcurl -- sh -c 'cat > /tmp/pipeline.proto' < contracts/pipeline/v1/pipeline.proto
MSYS_NO_PATHCONV=1 kubectl -n spotsquad exec grpcurl -- grpcurl -plaintext -import-path /tmp -proto pipeline.proto \
  pipeline:9090 pipeline.v1.LevelPipelineService/ListThemes
kubectl -n spotsquad delete pod grpcurl
```

That pod also matches the `backend` Service, which sends it some of the players' requests while it lives: do this when
nobody plays. Without the label, the same call has to time out. If it doesn't, the network policy isn't enforced.

## Smoke test

- [ ] `https://<domain>` shows the lobby, and `http://<domain>` redirects to it.
- [ ] Two browsers can join the same room.
- [ ] The scene shows up, with no CORS error in the console.
- [ ] A find shows on both screens.
- [ ] A miss starts the cooldown.
- [ ] `curl -i https://<domain>/actuator/health` gets the frontend's 404, not Spring's answer.
- [ ] During a round, `kubectl -n spotsquad delete pod <one backend pod>`: the round goes on, and any browser on
      that pod shows "Reconnecting" for a moment.

- [ ] `https://<domain>/admin` redirects to the login, and asks for the passkey after the password.

## When something is wrong

```bash
kubectl -n spotsquad get pods                       # what isn't Running and Ready?
kubectl -n spotsquad describe pod <pod>             # why: image not found, failed probe, out of memory
kubectl -n spotsquad logs deployment/backend        # add --previous after a crash
kubectl -n spotsquad top pods                       # memory, against the limits in the manifests
kubectl -n spotsquad describe certificate,challenge # HTTPS isn't coming up
```

## Checks (no cluster needed)

```bash
kubectl kustomize deploy/k8s
MSYS_NO_PATHCONV=1 docker run --rm -v "$(pwd -W 2>/dev/null || pwd)/deploy/k8s:/k8s:ro" aquasec/trivy:0.70.0 \
  config /k8s --severity HIGH,CRITICAL --exit-code 1
```
