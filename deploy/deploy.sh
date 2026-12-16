#!/usr/bin/env bash
# Deploys a commit of main that CI has already built: the latest one, or the one you name (to roll back).
# Only a module whose code changed gets a new image, so a frontend release leaves live games alone.
#
#   SPOTSQUAD_SERVER=root@<server-ip> deploy/deploy.sh [commit]
set -euo pipefail
cd "$(dirname "$0")/.."

# Always this cluster, whatever kubectl points at in your shell.
export KUBECONFIG="$HOME/.kube/spotsquad.yaml"
KUSTOMIZATION=deploy/k8s/kustomization.yaml
IMPORT_JOB=deploy/k8s/jobs/import-levels.yaml
CI_RUNS="https://api.github.com/repos/harisw/spotsquad/actions/workflows/ci.yml/runs"

tunnel_pid=""
tags_edited=false
applied=false

fail() {
  echo "error: $*" >&2
  exit 1
}

clean_up() {
  if [[ -n "$tunnel_pid" ]]; then kill "$tunnel_pid" 2>/dev/null || true; fi
  # Until the cluster has the new tags, Git shouldn't claim that it does.
  if $tags_edited && ! $applied; then git restore "$KUSTOMIZATION" "$IMPORT_JOB"; fi
}
trap clean_up EXIT

require_clean_main() {
  [[ "$(git branch --show-current)" == main ]] || fail "switch to main first"
  [[ -z "$(git status --porcelain deploy)" ]] || fail "deploy/ has uncommitted changes"
  git pull --ff-only
}

require_green_ci() {
  local runs
  runs="$(curl -fsS "$CI_RUNS?branch=main&event=push&status=success&head_sha=$1")" || fail "can't reach GitHub"
  if grep -q '"total_count": *0,' <<<"$runs"; then
    fail "CI isn't green for ${1:0:7} (yet?): https://github.com/harisw/spotsquad/actions"
  fi
}

current_tag() {
  sed -n "/spotsquad-$1/{n;s/.*newTag: *//p}" "$KUSTOMIZATION" | tr -d '\r'
}

# An unchanged module keeps its tag, so Kubernetes doesn't restart it.
set_tag_if_changed() {
  local module="$1" sha="$2"
  local paths=("$module")
  # Their images contain code generated from the gRPC contract.
  if [[ "$module" != frontend ]]; then paths+=(contracts/pipeline); fi
  if git diff --quiet "$(current_tag "$module")" "$sha" -- "${paths[@]}"; then
    echo "$module: unchanged"
    return
  fi
  echo "$module: $(current_tag "$module" | cut -c1-7) -> ${sha:0:7}"
  tags_edited=true
  sed -i "/spotsquad-$module/{n;s/newTag: .*/newTag: $sha/}" "$KUSTOMIZATION"
  if [[ "$module" == backend ]]; then
    sed -i "s#spotsquad-backend:.*#spotsquad-backend:$sha#" "$IMPORT_JOB"
  fi
}

# Not `get --raw /readyz`: Git Bash would turn that path into C:/Program Files/Git/readyz.
cluster_answers() {
  kubectl get namespace default --request-timeout=3s >/dev/null 2>&1
}

# The Kubernetes port is closed to the internet. A tunnel that's already open is used as it is.
open_tunnel() {
  if cluster_answers; then return; fi
  [[ -n "${SPOTSQUAD_SERVER:-}" ]] || fail "set SPOTSQUAD_SERVER=root@<server-ip>"
  echo "Opening the SSH tunnel..."
  ssh -N -o ExitOnForwardFailure=yes -L 6443:127.0.0.1:6443 "$SPOTSQUAD_SERVER" &
  tunnel_pid=$!
  for _ in {1..60}; do # long enough to type a password
    if cluster_answers; then return; fi
    kill -0 "$tunnel_pid" 2>/dev/null || fail "the SSH tunnel closed"
    sleep 1
  done
  kubectl get namespace default --request-timeout=3s || true # this time, show why
  fail "the cluster doesn't answer through the tunnel"
}

confirm_changes() {
  local changes status=0 answer
  changes="$(kubectl diff -k deploy/k8s)" || status=$?
  ((status <= 1)) || fail "kubectl diff failed" # 1 only means that there are differences
  if ((status == 0)); then
    echo "The cluster is already up to date."
    return
  fi
  echo "$changes"
  if grep -q 'apps.v1.Deployment.spotsquad.backend' <<<"$changes"; then
    echo "WARNING: the backend restarts, which ends every live game."
  fi
  read -rp "Deploy this? [y/N] " answer
  [[ "$answer" == [yY] ]] || fail "cancelled, nothing was deployed"
}

roll_out() {
  applied=true # even a half-finished apply may have changed the cluster
  kubectl apply -k deploy/k8s
  for module in backend frontend pipeline; do
    kubectl -n spotsquad rollout status "deployment/$module" --timeout=300s ||
      fail "$module didn't come up. See 'When something is wrong' in deploy/README.md.
To go back: git restore deploy/k8s, then deploy/deploy.sh <commit of the last 'deploy' in git log>"
  done
}

# So Git says what is running.
record() {
  if git diff --quiet -- "$KUSTOMIZATION" "$IMPORT_JOB"; then return; fi
  git commit -m "chore(infra): deploy ${1:0:7}" -- "$KUSTOMIZATION" "$IMPORT_JOB"
  git push
}

require_clean_main
sha="$(git rev-parse --verify "${1:-HEAD}^{commit}")"
require_green_ci "$sha"
open_tunnel
set_tag_if_changed backend "$sha"
set_tag_if_changed frontend "$sha"
set_tag_if_changed pipeline "$sha"
confirm_changes
roll_out
record "$sha"
echo "Done: https://spotsquad.harisw.com"
