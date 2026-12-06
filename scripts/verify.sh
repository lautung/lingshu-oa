#!/usr/bin/env sh
set -eu

repo_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)

# 安全扫描报告转义自测已并入 web 的 verify:static（check:security-report），
# 这里不再重复跑；本地与 CI 两条链因此共用同一步。
npm --prefix "$repo_root/web" run verify

if [ "${VERIFY_VERBOSE:-0}" = "1" ]; then
  (
    cd "$repo_root/server"
    mvn -pl lingshu-oa-server -am test
  )
  exit 0
fi

# 服务端单次全量测试会输出约 8MB 结构化 JSON 日志；默认落临时文件并只向 stdout 打印
# Tests run 与 Reactor Summary，失败时保留完整日志路径供排障（VERIFY_VERBOSE=1 可还原原始输出）。
mvn_log=$(mktemp "${TMPDIR:-/tmp}/lingshu-verify-mvn.XXXXXX.log")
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
else
  grep -E '^\[(ERROR|WARNING)\]|<<< (FAILURE|ERROR)!|Tests run:.*(Failures|Errors): [1-9]|Reactor Summary|BUILD FAILURE|lingshu-oa-.* (FAILURE|SKIPPED)' "$mvn_log" | tail -n 120 || true
  echo "Maven verification failed (exit ${mvn_status}). Full log: ${mvn_log}" >&2
  exit "$mvn_status"
fi
