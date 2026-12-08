#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -lt 2 ]; then
  printf 'Usage: %s <branch> <worktree-path> [base-ref]\n' "$0" >&2
  exit 2
fi

branch="$1"
wt_path="$2"
base_ref="${3:-main}"
main_root="$(git rev-parse --show-toplevel)"

if git show-ref --verify --quiet "refs/heads/${branch}"; then
  git worktree add "${wt_path}" "${branch}"
else
  git worktree add -b "${branch}" "${wt_path}" "${base_ref}"
fi

if [ ! -d "${wt_path}/web/node_modules" ] && [ -d "${main_root}/web/node_modules" ]; then
  if [ "$(uname -s)" = "Darwin" ]; then
    if ! cp -Rc "${main_root}/web/node_modules" "${wt_path}/web/node_modules"; then
      rm -rf "${wt_path}/web/node_modules"
      npm --prefix "${wt_path}/web" ci --prefer-offline
    fi
  else
    npm --prefix "${wt_path}/web" ci --prefer-offline
  fi
fi
