#!/usr/bin/env bash
# Says which parts of the repo changed since a commit, in the format of $GITHUB_OUTPUT.
# Without a usable commit, everything counts as changed: building too much is safe, building too little isn't.
#
#   .github/changed-modules.sh <base-commit>
set -euo pipefail

BASE="${1:-}"
changed=()
unchanged=()

has_changed() {
  # A change to CI itself has to prove that every job still works.
  ! git diff --quiet "$BASE" HEAD -- .github "$@" 2>/dev/null
}

# The paths after the module are the files outside it that its tests read.
check() {
  local module="$1"
  if has_changed "$@"; then changed+=("\"$module\""); else unchanged+=("$module"); fi
}

check backend contracts frontend/src/contracts
check frontend
check pipeline contracts

echo "modules=[$(IFS=,; echo "${changed[*]}")]"
echo "unchanged_modules=${unchanged[*]}"
echo "contracts=$(has_changed contracts && echo true || echo false)"
echo "manifests=$(has_changed deploy && echo true || echo false)"
