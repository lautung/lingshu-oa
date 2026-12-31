#!/usr/bin/env sh
set -eu

repo_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)

# 回退路径（#613 T09）：不经 Nx，直接串行调用原生命令（排障/无根依赖时使用）。
if [ "${VERIFY_NATIVE:-0}" = "1" ]; then
  if [ "${VERIFY_VERBOSE:-0}" = "1" ]; then
    CI=true npm --prefix "$repo_root/web" run verify
    (
      cd "$repo_root/server"
      mvn -B -pl lingshu-oa-server -am test
    )
    exit 0
  fi

  # 前端 prettier/vitest 与服务端全量测试在终端下会刷出数千行进度与结构化日志；
  # 默认落临时文件并只打印摘要行，失败时保留完整日志路径供排障（VERIFY_VERBOSE=1 可还原原始输出）。
  # macOS BSD mktemp 要求 XXXXXX 位于模板末尾，加 .log 后缀会导致不展开而在二次失败后报 File exists。
  active_log=''
  cleanup_on_signal() {
    if [ -n "$active_log" ]; then
      rm -f "$active_log"
    fi
    exit 130
  }
  trap cleanup_on_signal INT TERM

  web_log=$(mktemp "${TMPDIR:-/tmp}/lingshu-verify-web.XXXXXX")
  active_log=$web_log
  set +e
  CI=true npm --prefix "$repo_root/web" run verify >"$web_log" 2>&1
  web_status=$?
  set -e

  if [ "$web_status" -eq 0 ]; then
    grep -E '(ok \(|All matched files|Test Files |Tests |Duration )' "$web_log" || true
    rm -f "$web_log"
    active_log=''
  else
    tail -n 120 "$web_log" || true
    active_log=''
    echo "Web verification failed (exit ${web_status}). Full log: ${web_log}" >&2
    exit "$web_status"
  fi

  mvn_log=$(mktemp "${TMPDIR:-/tmp}/lingshu-verify-mvn.XXXXXX")
  active_log=$mvn_log
  set +e
  (
    cd "$repo_root/server"
    mvn -B -pl lingshu-oa-server -am test >"$mvn_log" 2>&1
  )
  mvn_status=$?
  set -e

  if [ "$mvn_status" -eq 0 ]; then
    grep -E '^\[INFO\] (Tests run:|Reactor Summary|BUILD SUCCESS|Total time:|Finished at:|lingshu-oa-.* (SUCCESS|SKIPPED))' "$mvn_log" || true
    rm -f "$mvn_log"
    active_log=''
  else
    mvn_summary=$(grep -E '^\[(ERROR|WARNING)\]|<<< (FAILURE|ERROR)!|Tests run:.*(Failures|Errors): [1-9]|Reactor Summary|BUILD FAILURE|lingshu-oa-.* (FAILURE|SKIPPED)' "$mvn_log" | tail -n 120 || true)
    if [ -n "$mvn_summary" ]; then
      printf '%s\n' "$mvn_summary"
    else
      tail -n 120 "$mvn_log" || true
    fi
    active_log=''
    echo "Maven verification failed (exit ${mvn_status}). Full log: ${mvn_log}" >&2
    exit "$mvn_status"
  fi
  exit 0
fi

# 默认路径：Nx 是唯一跨项目任务调度层（ADR 0106），并行执行 web:verify 与 server:verify。
# - NX_PARALLEL（默认 3）/ VERIFY_SERIAL=1：限制跨项目并发任务数（避免嵌套并发过载）。
# - VERIFY_FAIL_FAST=1：任一任务失败后停止调度其余任务（Nx --nxBail）；默认跑完并汇总失败。
# - VERIFY_VERBOSE=1：等价 --output-style=static（完整输出）；默认 summary（成功折叠、
#   失败任务给出尾部与完整日志路径）。
# - NX_SKIP_NX_CACHE=true（verify-fresh）：强制重跑任务但保留下载缓存。
# - Ctrl-C / TERM：转发终止信号给 Nx 并清理临时日志，退出码保留 130/143。
NX_BIN=${VERIFY_NX_BIN:-"$repo_root/node_modules/.bin/nx"}
if [ ! -x "$NX_BIN" ]; then
  echo "ERROR: 缺少 ${NX_BIN}：先在仓库根执行 npm ci（Nx 工程依赖，ADR 0106；也可 VERIFY_NATIVE=1 走原生命令）" >&2
  exit 1
fi

parallel=${NX_PARALLEL:-3}
if [ "${VERIFY_SERIAL:-0}" = "1" ]; then
  parallel=1
fi
output_style=${VERIFY_OUTPUT_STYLE:-summary}
if [ "${VERIFY_VERBOSE:-0}" = "1" ]; then
  output_style=static
fi

nx_log=$(mktemp "${TMPDIR:-/tmp}/lingshu-verify-nx.XXXXXX")
nx_pid=''
finish() {
  status=$?
  trap - EXIT INT TERM
  if [ -n "$nx_pid" ] && kill -0 "$nx_pid" 2> /dev/null; then
    kill -TERM "$nx_pid" 2> /dev/null || true
    wait "$nx_pid" 2> /dev/null || true
  fi
  rm -f "$nx_log"
  exit "$status"
}
trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

set -- run-many -t verify -p web,server --parallel="$parallel" --output-style="$output_style"
if [ "${VERIFY_FAIL_FAST:-0}" = "1" ]; then
  set -- "$@" --nxBail
fi

NX_DAEMON=${NX_DAEMON:-false} "$NX_BIN" "$@" >"$nx_log" 2>&1 &
nx_pid=$!
set +e
wait "$nx_pid"
status=$?
set -e
nx_pid=''
cat "$nx_log"
rm -f "$nx_log"
exit "$status"
