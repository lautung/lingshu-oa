#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -lt 2 ]; then
  printf 'Usage: %s <branch> <worktree-path> [base-ref]\n' "$0" >&2
  exit 2
fi

branch="$1"
wt_path="$2"
base_ref="${3:-dev}"
main_root="$(git rev-parse --show-toplevel)"

if git show-ref --verify --quiet "refs/heads/${branch}"; then
  git worktree add "${wt_path}" "${branch}"
else
  git worktree add -b "${branch}" "${wt_path}" "${base_ref}"
fi

# #613 T04：根（Nx 工程依赖）与 web 依赖各自准备；两个 worktree 的 .nx 状态、
# 构建产物与测试报告天然按工作目录隔离（都在各自树内，且已 gitignore）。
# macOS 走 APFS clonefile 零拷贝；其它平台或主检出缺依赖时退到 npm ci --prefer-offline。
prepare_deps() {
  local rel="$1"
  local target="${wt_path}/${rel}/node_modules"
  if [ -d "${target}" ] || [ -L "${target}" ]; then
    return 0
  fi
  mkdir -p "${wt_path}/${rel}"
  if [ -d "${main_root}/${rel}/node_modules" ] && [ "$(uname -s)" = "Darwin" ]; then
    if cp -Rc "${main_root}/${rel}/node_modules" "${target}"; then
      return 0
    fi
    rm -rf "${target}"
  fi
  if [ "${rel}" = "." ]; then
    npm --prefix "${wt_path}" ci --prefer-offline
  else
    npm --prefix "${wt_path}/${rel}" ci --prefer-offline
  fi
}

prepare_deps "web"
prepare_deps "."
