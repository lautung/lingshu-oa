#!/usr/bin/env sh
set -eu

repo_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)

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
