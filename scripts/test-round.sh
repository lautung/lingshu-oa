#!/usr/bin/env bash
# 五类测试一键复跑（#119）：把 docs/testing/plan.md §8 的入口按「接口 → 功能 → 性能 →
# 安全 → 兼容性」串起来，每步打印耗时并写入 $OUT/timings.tsv。
#
#   ./scripts/test-round.sh all          # 全流程（含性能全档位，约 50–60 min）
#   ./scripts/test-round.sh clean        # 干净起栈 + 26 项基线检查 + 冒烟 + 基线快照
#   ./scripts/test-round.sh api          # 接口套件两轮（要求干净数据态）
#   ./scripts/test-round.sh functional   # 真实栈功能套件
#   ./scripts/test-round.sh perf         # 造数 10k + 快照 + 全档位（约 40 min）
#   ./scripts/test-round.sh security     # 恢复基线快照 + 76 条定向 + ZAP + 存储型 XSS
#   ./scripts/test-round.sh compat       # 兼容性矩阵 + 真实栈 smoke
#   ./scripts/test-round.sh compat-static # 只跑静态兼容矩阵（生产构建 + vite preview，不依赖后端）
#   ./scripts/test-round.sh fast         # 日常快速真栈验证：起栈 + 重置考勤测试数据 + 单轮接口 + 功能（约 3–5 min）
#   ./scripts/test-round.sh ci-stack     # 干净起栈 + 接口 + 功能（push dev/main 用；兼容矩阵由 compat-static 并行跑）
#   ./scripts/test-round.sh ci-security  # 干净起栈 + 76 条定向 + ZAP + 存储型 XSS（周任务用）
#
# 环境变量（括号内为默认值）：
#   DEMO_ORIGIN      (http://localhost:9530)  浏览器/接口套件入口
#   E2E_ORIGIN       (http://127.0.0.1:9530)  兼容性矩阵页面入口（nginx 生产构建）
#   COMPAT_STATIC_ORIGIN (http://127.0.0.1:4173) compat-static 的预览入口
#   COMPAT_PROJECTS  (空)                     限定兼容性矩阵 project，空格分隔（CI 按浏览器拆分）
#   SKIP_BUILD=1     跳过镜像重建（只 `up -d --wait`，由外部先构建好镜像，如 CI 的 Buildx 阶段）
#   API_ROUNDS       (2)                      接口套件轮数；CI 用 1
#   MAVEN_MIRROR_URL / NPM_REGISTRY (空)      受限网络构建镜像源，透传 compose build
#                                             （api/functional/compat/security 会先重建镜像，SKIP_BUILD=1 除外）
#   BASE_SNAPSHOT    (/tmp/lingshu-oa-base-snapshot)  clean 产出的干净基线快照
#   OUT              (docs/testing/evidence/<日期>-clean-rerun) 证据目录
#   ZAP_HOME         (/tmp/zap/ZAP_2.17.0)    ZAP Core 解压目录（下载配方见 docs/agents/testing.md「安全套件」）
#   PERF_TARGET / PERF_FINISHED (10000 / 4000)
#   FORCE=1          允许覆盖已存在的证据文件（ZAP/security-scan 的重跑保护）
#
# 前置：Docker Desktop（8 GB 可用内存）、Node 22+、JDK 21；端口 5432/6379/9000/9001/8800/9530
# 空闲。安全/性能只打本机 Compose，不做 DoS 与主动扫描（#113）。
set -euo pipefail

repo_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$repo_root"

# #613 T08：测试轮默认使用按 worktree 与用途隔离的栈（项目名/端口/卷/子网，状态在 .cache/stack/）；
# CI 显式给出 COMPOSE_PROJECT_NAME（regression）或使用外部服务（STACK_EXTERNAL=1）时沿用调用方配置。
if [ "${STACK_EXTERNAL:-0}" != "1" ] && [ -z "${COMPOSE_PROJECT_NAME:-}" ]; then
  eval "$(node scripts/stack.mjs env --purpose "${STACK_PURPOSE:-integration}")"
fi

DEMO_ORIGIN=${DEMO_ORIGIN:-http://localhost:9530}
E2E_ORIGIN=${E2E_ORIGIN:-http://127.0.0.1:9530}
COMPAT_STATIC_ORIGIN=${COMPAT_STATIC_ORIGIN:-http://127.0.0.1:4173}
# 预览端口从入口 URL 提取，避免两处各写一个数字后漂移。
COMPAT_STATIC_PORT=$(printf '%s' "$COMPAT_STATIC_ORIGIN" | sed -E 's#^[a-z]+://[^/:]+:([0-9]+).*#\1#')
case "$COMPAT_STATIC_PORT" in
  '' | *[!0-9]*)
    printf 'ERROR: COMPAT_STATIC_ORIGIN 必须带端口（形如 http://127.0.0.1:4173）：%s\n' \
      "$COMPAT_STATIC_ORIGIN" >&2
    exit 1
    ;;
esac
COMPAT_PROJECTS=${COMPAT_PROJECTS:-}
BASE_SNAPSHOT=${BASE_SNAPSHOT:-/tmp/lingshu-oa-base-snapshot}
OUT=${OUT:-docs/testing/evidence/$(date +%Y-%m-%d)-clean-rerun}
ZAP_HOME=${ZAP_HOME:-/tmp/zap/ZAP_2.17.0}
# #529：k6 镜像钉到 multi-arch manifest digest，与 perf/ops/round.sh 使用同一引用。
K6_IMAGE=grafana/k6:2.3.0@sha256:2dd4756ec6e14e62778916e1eb850108e4b499304c02df56760fa0bdb0fba0b8
PERF_TARGET=${PERF_TARGET:-10000}
PERF_FINISHED=${PERF_FINISHED:-4000}
FORCE=${FORCE:-0}
SKIP_BUILD=${SKIP_BUILD:-0}
case "$SKIP_BUILD" in
  0 | 1) ;;
  *)
    printf 'ERROR: SKIP_BUILD 只能是 0 或 1\n' >&2
    exit 1
    ;;
esac
# 子脚本（perf/ops/restore.sh、round.sh 等）与 compose 构建都要看到同一份策略。
export SKIP_BUILD
API_ROUNDS=${API_ROUNDS:-2}
[ "$API_ROUNDS" -ge 1 ] 2> /dev/null || { printf 'ERROR: API_ROUNDS 必须是 >=1 的整数\n' >&2; exit 1; }
web_dir=web
timings="$OUT/timings.tsv"

usage() {
  cat <<'EOF'
五类测试一键复跑（#119）：把 docs/testing/plan.md §8 的入口按「接口 → 功能 → 性能 →
安全 → 兼容性」串起来，每步打印耗时并写入 $OUT/timings.tsv。

  ./scripts/test-round.sh all          # 全流程（含性能全档位，约 50–60 min）
  ./scripts/test-round.sh clean        # 干净起栈 + 26 项基线检查 + 冒烟 + 基线快照
  ./scripts/test-round.sh api          # 接口套件两轮（要求干净数据态）
  ./scripts/test-round.sh functional   # 真实栈功能套件
  ./scripts/test-round.sh perf         # 造数 10k + 快照 + 全档位（约 40 min）
  ./scripts/test-round.sh security     # 恢复基线快照 + 76 条定向 + ZAP + 存储型 XSS
  ./scripts/test-round.sh compat       # 兼容性矩阵 + 真实栈 smoke
  ./scripts/test-round.sh compat-static # 只跑静态兼容矩阵（生产构建 + vite preview，不依赖后端）
  ./scripts/test-round.sh fast         # 日常快速真栈验证：起栈 + 重置考勤测试数据 + 单轮接口 + 功能（约 3–5 min）
  ./scripts/test-round.sh ci-stack     # 干净起栈 + 接口 + 功能（push dev/main 用；兼容矩阵由 compat-static 并行跑）
  ./scripts/test-round.sh ci-security  # 干净起栈 + 76 条定向 + ZAP + 存储型 XSS（周任务用）

环境变量（括号内为默认值）：
  DEMO_ORIGIN      (http://localhost:9530)  浏览器/接口套件入口
  E2E_ORIGIN       (http://127.0.0.1:9530)  兼容性矩阵页面入口（nginx 生产构建）
  STACK_PURPOSE    (integration)            隔离栈用途：integration 或 regression（本地派生命名/端口/子网，状态在 .cache/stack/）
  STACK_EXTERNAL=1                          使用已有外部服务（DEMO_ORIGIN），不启动/不重置 compose
  COMPOSE_PROJECT_NAME (空=按 worktree 隔离) 显式项目名（CI 的 regression）；本地默认派生 lingshu-it-* / lingshu-reg-*
  COMPAT_STATIC_ORIGIN (http://127.0.0.1:4173) compat-static 的预览入口
  COMPAT_PROJECTS  (空)                     限定兼容性矩阵 project，空格分隔（CI 按浏览器拆分）
  SKIP_BUILD=1     跳过镜像重建（只 `up -d --wait`，由外部先构建好镜像，如 CI 的 Buildx 阶段）
  API_ROUNDS       (2)                      接口套件轮数；CI 用 1
  MAVEN_MIRROR_URL / NPM_REGISTRY (空)      受限网络构建镜像源，透传 compose build
                                            （api/functional/compat/security 会先重建镜像，SKIP_BUILD=1 除外）
  BASE_SNAPSHOT    (/tmp/lingshu-oa-base-snapshot)  clean 产出的干净基线快照
  OUT              (docs/testing/evidence/<日期>-clean-rerun) 证据目录
  ZAP_HOME         (/tmp/zap/ZAP_2.17.0)    ZAP Core 解压目录（下载配方见 docs/agents/testing.md「安全套件」）
  PERF_TARGET / PERF_FINISHED (10000 / 4000)
  FORCE=1          允许覆盖已存在的证据文件（ZAP/security-scan 的重跑保护）

前置：Docker Desktop（8 GB 可用内存）、Node 22+、JDK 21；端口 5432/6379/9000/9001/8800/9530
空闲。安全/性能只打本机 Compose，不做 DoS 与主动扫描（#113）。
EOF
}

say() { printf '>> [%s] %s\n' "$(date +%H:%M:%S)" "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

# step <名称> <命令...>：计时并记录到 $OUT/timings.tsv。
step() {
  local label=$1
  shift
  local started ended
  started=$(date +%s)
  say "开始：$label"
  "$@"
  ended=$(date +%s)
  local seconds=$((ended - started))
  printf '%s\t%s\t%s\n' "$(date +%Y-%m-%dT%H:%M:%S)" "$label" "$seconds" >> "$timings"
  say "完成：${label}（${seconds}s）"
}

need() {
  command -v "$1" > /dev/null 2>&1 || die "缺少命令：$1"
}

preflight() {
  mkdir -p "$OUT"
  [ -f "$timings" ] || printf 'time\tstep\tseconds\n' > "$timings"
  need node
  need curl
  need jq
  if [ "${STACK_EXTERNAL:-0}" != "1" ]; then
    need docker
    docker compose version > /dev/null 2>&1 || die "Docker Compose v2 不可用"
  fi
  [ -d "$web_dir/node_modules" ] || die "缺少 $web_dir/node_modules：先 cd $web_dir && npm ci"
}

require_k6() {
  docker image inspect "$K6_IMAGE" > /dev/null 2>&1 || die \
    "缺少 ${K6_IMAGE}。受限网络获取：crane pull --platform linux/arm64 ${K6_IMAGE} k6.tar && docker load -i k6.tar"
}

require_zap() {
  if [ ! -d "$ZAP_HOME" ] || [ ! -f "$ZAP_HOME/zap.sh" ] || [ ! -x "$ZAP_HOME/zap.sh" ]; then
    die "缺少可执行 ZAP Core：${ZAP_HOME}/zap.sh（下载配方见 docs/agents/testing.md「安全套件」，可用 ZAP_HOME 覆盖）"
  fi
}

# 兼容性矩阵与真实栈 smoke 都依赖 nginx 生产构建；dev server 是本地开发路径，不在复跑口径内。
require_stack_origin() {
  curl -sf "$DEMO_ORIGIN/dev-api/actuator/health" > /dev/null \
    || curl -sf "$DEMO_ORIGIN" > /dev/null \
    || die "$DEMO_ORIGIN 不可用，先起 Compose 栈（./scripts/test-round.sh clean）"
}

# 考勤用例会在库里留下已通过的请假单/流水/一次性测试账号（#531）：api / functional
# 复用已有卷时先清掉这些测试产物，保留演示种子（alice 入组、40 小时年假、节假日）。
# 不清 process 记录：审批历史本身不参与考勤造数，清空会破坏跨轮审批引用。
# #646：数据库已切到 PostgreSQL，SQL 用 PG 语法（make_date/EXTRACT），凭据取容器内 POSTGRES_* 环境变量。
reset_attendance_test_data() {
  local sql
  sql="DELETE FROM attendance_leave; DELETE FROM attendance_overtime; DELETE FROM attendance_punch; DELETE FROM attendance_leave_ledger WHERE remark IS NULL OR remark <> '演示年假发放（5 天）'; DELETE FROM attendance_group_member WHERE user_id IN (SELECT id FROM sys_user WHERE username LIKE 'attst%' OR is_deleted = 1); UPDATE sys_user SET is_deleted = 1, username = NULL, status = 0 WHERE username LIKE 'attst%'; DELETE FROM attendance_holiday WHERE name IN ('演示补班', '接口测试补班'); UPDATE attendance_holiday SET day_type = 1 WHERE holiday_date IN (make_date(EXTRACT(YEAR FROM CURRENT_DATE)::int, 1, 1), make_date(EXTRACT(YEAR FROM CURRENT_DATE)::int, 5, 1), make_date(EXTRACT(YEAR FROM CURRENT_DATE)::int, 5, 2), make_date(EXTRACT(YEAR FROM CURRENT_DATE)::int, 5, 3), make_date(EXTRACT(YEAR FROM CURRENT_DATE)::int, 10, 1), make_date(EXTRACT(YEAR FROM CURRENT_DATE)::int, 10, 2), make_date(EXTRACT(YEAR FROM CURRENT_DATE)::int, 10, 3));"
  step "attendance: reset test data" \
    docker compose exec -T postgres sh -c \
    'PGPASSWORD="$POSTGRES_PASSWORD" psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "$1"' sh "$sql"
}

# 套件打的是正在跑的镜像。源码改过而没重建时，`up -d` 会沿用旧 jar：
# 新用例红得莫名其妙，旧套件则对着旧代码假绿。带 --build 起一次，有层缓存时只是几秒。
#
# 组合流程（clean/ci-stack/all/fast）已经在本轮构建过一次，后续 phase 不该再重建：
# `stack_built=1` 让后续 refresh_stack 直接复用。CI 里镜像由 Buildx 单独构建，
# 用 `SKIP_BUILD=1` 只 `up -d --wait`（#315）。
stack_built=0

# bring_up_stack <标签> [全部服务]：构建策略统一在这里判定，避免 ci-stack/clean/refresh 各写一份。
# 传 "all" 时拉起整个 compose（含 postgres/redis/minio），否则只拉起两个业务服务。
# SKIP_BUILD=1 用 `--no-build`：镜像缺失时直接报错，而不是悄悄回退成从源码重建。
bring_up_stack() {
  local label=$1
  local scope=${2:-services}
  local stack_args=(ensure --purpose "${STACK_PURPOSE:-integration}" --scope "$scope")
  if [ "${STACK_EXTERNAL:-0}" = "1" ]; then
    step "${label}: external stack health" \
      node scripts/stack.mjs health --purpose "${STACK_PURPOSE:-integration}" --origin "$DEMO_ORIGIN"
  elif [ "$SKIP_BUILD" = 1 ]; then
    if [ "$scope" = all ]; then
      step "${label}: up --no-build --wait（SKIP_BUILD=1，复用外部构建的镜像）" \
        node scripts/stack.mjs "${stack_args[@]}" --no-build
    else
      step "${label}: up --no-build --wait（SKIP_BUILD=1，复用外部构建的镜像）" \
        node scripts/stack.mjs "${stack_args[@]}" --no-build
    fi
  else
    if [ "$scope" = all ]; then
      step "${label}: up --build --wait" node scripts/stack.mjs "${stack_args[@]}" --build
    else
      step "${label}: up --build --wait lingshu-oa-server client" \
        node scripts/stack.mjs "${stack_args[@]}" --build
    fi
  fi
  stack_built=1
}

# 销毁数据卷前统一走归属校验：开发栈与外部服务不可被测试重置（#613 T08）。
reset_stack_volumes() {
  local label=$1
  if [ "${STACK_EXTERNAL:-0}" = "1" ]; then
    die "STACK_EXTERNAL=1：外部服务不可被测试重置（拒绝 down --volumes）"
  fi
  step "$label" node scripts/stack.mjs reset --purpose "${STACK_PURPOSE:-integration}" --volumes
}

refresh_stack() {
  if [ "$stack_built" = 1 ]; then
    say "跳过镜像重建：本轮已构建过（stack_built=1）"
    return 0
  fi
  bring_up_stack "stack"
}

# security 紧接会通过 restore.sh 执行 `down --volumes`，不需要提前起栈等待健康；
# 但单独运行 security 时仍要先确保业务服务镜像已按当前源码构建（跳过策略与 refresh_stack 一致）。
ensure_services_built() {
  if [ "${STACK_EXTERNAL:-0}" = "1" ]; then
    say "外部服务：跳过镜像构建"
    return 0
  fi
  if [ "$stack_built" = 1 ]; then
    say "跳过镜像构建：本轮已构建过（stack_built=1）"
    return 0
  fi
  if [ "$SKIP_BUILD" = 1 ]; then
    say "跳过镜像构建：SKIP_BUILD=1（复用外部构建的镜像）"
    return 0
  fi
  step "security: build services" docker compose build lingshu-oa-server client
  stack_built=1
}

snapshot_base() {
  say "制作干净基线快照 → $BASE_SNAPSHOT"
  perf/ops/snapshot.sh
  rm -rf "$BASE_SNAPSHOT"
  mkdir -p "$BASE_SNAPSHOT"
  cp -a perf/snapshot/. "$BASE_SNAPSHOT/"
}

require_base_snapshot() {
  local hint="先跑 ./scripts/test-round.sh clean"
  if [ "${1:-}" = "security" ]; then
    hint="${hint}；单跑安全整轮可改用 ./scripts/test-round.sh ci-security"
  fi
  [ -f "$BASE_SNAPSHOT/postgres.sql.gz" ] || die "缺少基线快照 ${BASE_SNAPSHOT}（${hint}）"
}

restore_base() {
  require_base_snapshot
  say "恢复干净基线快照 → perf/snapshot"
  rm -rf perf/snapshot
  mkdir -p perf/snapshot
  cp -a "$BASE_SNAPSHOT/." perf/snapshot/
}

phase_clean() {
  preflight
  reset_stack_volumes "clean: down --volumes --remove-orphans"
  bring_up_stack "clean" all
  step "clean: baseline-check" ./scripts/compose-baseline-check.sh
  step "clean: demo-smoke" node scripts/compose-demo-smoke.mjs
  step "clean: snapshot" snapshot_base
}

phase_api() {
  preflight
  refresh_stack
  require_stack_origin
  reset_attendance_test_data
  local round
  for ((round = 1; round <= API_ROUNDS; round++)); do
    step "api: round ${round}/${API_ROUNDS}" env DEMO_ORIGIN="$DEMO_ORIGIN" npm --prefix "$web_dir" run test:api
  done
  mkdir -p "$OUT/api"
  cp "$web_dir/test-results/api/junit.xml" "$OUT/api/junit.xml"
  # raw report.json 按大件规范不入仓（#122），蒸馏成 stats+用例清单：76 例已 103KB 超限。
  jq '{stats: .stats, tests: [.. | objects | select(has("ok")) | {title: .title, ok: .ok}]}' \
    "$web_dir/test-results/api/report.json" > "$OUT/api/summary.json"
}

phase_functional() {
  preflight
  refresh_stack
  require_stack_origin
  reset_attendance_test_data
  step "functional: e2e-stack" env DEMO_ORIGIN="$DEMO_ORIGIN" npm --prefix "$web_dir" run test:e2e:stack
  # e2e-stack 的 config 在 tests/e2e-stack 下，JSON/JUnit 相对 config 目录落盘。
  mkdir -p "$OUT/functional"
  cp "$web_dir/tests/e2e-stack/test-results/e2e-stack/report.xml" "$OUT/functional/junit.xml"
  jq '{stats: .stats, tests: [.. | objects | select(has("ok")) | {title: .title, ok: .ok}]}' \
    "$web_dir/tests/e2e-stack/test-results/e2e-stack/report.json" > "$OUT/functional/summary.json"
}

phase_perf() {
  preflight
  require_k6
  require_base_snapshot
  # 造数在宿主机执行：seed.mjs 直连 localhost:8800/9000，预签名 URL 的 Host 与签名一致。
  # 不要改成容器内执行并改写 MINIO_PUT_BASE —— Host 参与 SigV4 签名，PUT 会 403。
  step "perf: sync base" restore_base
  step "perf: restore base" perf/ops/restore.sh slow-seed.log
  step "perf: seed ${PERF_TARGET}/${PERF_FINISHED}" env TARGET="$PERF_TARGET" FINISHED="$PERF_FINISHED" node perf/seed.mjs
  step "perf: snapshot" perf/ops/snapshot.sh
  perf/ops/row-counts.sh > perf/results/rows-seed.txt 2> /dev/null || true
  step "perf: smoke" perf/ops/round.sh smoke smoke
  step "perf: baseline-1" perf/ops/round.sh baseline-1 baseline
  step "perf: baseline-2" perf/ops/round.sh baseline-2 baseline
  step "perf: baseline-3" perf/ops/round.sh baseline-3 baseline
  step "perf: mid-1" perf/ops/round.sh mid-1 mid
  step "perf: stress-1" perf/ops/round.sh stress-1 stress
  step "perf: attachment-1" perf/ops/round.sh attachment-1 baseline perf/attachment.js
  mkdir -p "$OUT/perf"
  cp perf/results/seed-summary.json "$OUT/perf/seed-summary.json"
  cp perf/results/rows-seed.txt "$OUT/perf/rows-seed.txt" 2> /dev/null || true
  for name in smoke baseline-1 baseline-2 baseline-3 mid-1 stress-1 attachment-1; do
    cp "perf/results/$name.txt" "$OUT/perf/k6-console-$name.txt"
    jq '{name, scenarios, metrics: (.metrics | with_entries(.value |= {values, thresholds}))}' \
      "perf/results/$name.json" > "$OUT/perf/k6-summary-$name.json"
    cp "perf/results/rows-$name.txt" "$OUT/perf/rows-$name.txt" 2> /dev/null || true
    # 慢日志复制成 .txt：仓库 .gitignore 忽略 *.log，证据需要能直接入仓。
    cp "perf/results/slow-$name.log" "$OUT/perf/slow-$name.txt" 2> /dev/null || true
    if [ -f "perf/results/stats-$name.csv.gz" ]; then
      cp "perf/results/stats-$name.csv.gz" "$OUT/perf/stats-$name.csv.gz"
    elif [ -f "perf/results/stats-$name.csv" ]; then
      gzip -c "perf/results/stats-$name.csv" > "$OUT/perf/stats-$name.csv.gz"
    fi
  done
}

security_suite() {
  mkdir -p "$OUT/security"
  local force=()
  [ "$FORCE" = 1 ] && force=(--force)
  # 隔离栈的 SERVER_PORT 与默认 8800 不同；脚本/浏览器直连后端用例统一走 API_ORIGIN。
  local api_origin=${API_ORIGIN:-http://localhost:${SERVER_PORT:-8800}}
  step "security: directed scan" env DEMO_ORIGIN="$DEMO_ORIGIN" API_ORIGIN="$api_origin" \
    node scripts/security-scan.mjs --out "$OUT/security" ${force[@]+"${force[@]}"}
  step "security: zap passive" env DEMO_ORIGIN="$DEMO_ORIGIN" API_ORIGIN="$api_origin" ZAP_HOME="$ZAP_HOME" \
    node scripts/zap-baseline.mjs --out "$OUT/security" ${force[@]+"${force[@]}"}
  # 完整 ZAP HTML/JSON 不入仓（证据规范 #122），留在本机。
  # 同一 OUT 名重复运行时，`mv` 到已存在的目标目录会嵌套成 zap-full/zap-full（#538）；
  # 先移除旧目录再移入，保持 /tmp/security-evidence-full/<轮次>/zap-full/ 单层约定。
  local zap_full="/tmp/security-evidence-full/$(basename "$OUT")"
  if [ -d "$OUT/security/zap-full" ]; then
    mkdir -p "$zap_full"
    rm -rf "$zap_full/zap-full"
    mv "$OUT/security/zap-full" "$zap_full/zap-full"
    say "完整 ZAP 报告：$zap_full/zap-full/zap-report.html"
  fi
  step "security: stored xss" env DEMO_ORIGIN="$DEMO_ORIGIN" API_ORIGIN="$api_origin" \
    npm --prefix "$web_dir" run test:security
  cp "$web_dir/tests/security/test-results/xss-report.json" "$OUT/security/xss-report.json"
  cp "$web_dir/tests/security/test-results/xss-report.xml" "$OUT/security/junit-xss.xml"
}

phase_security() {
  preflight
  require_zap
  require_base_snapshot security
  ensure_services_built
  step "security: sync base" restore_base
  step "security: restore base" perf/ops/restore.sh slow-security.log
  security_suite
}

phase_ci_security() {
  preflight
  require_zap
  reset_stack_volumes "ci-security: down --volumes"
  bring_up_stack "ci-security" all
  step "ci-security: baseline-check" ./scripts/compose-baseline-check.sh
  step "ci-security: demo-smoke" node scripts/compose-demo-smoke.mjs
  security_suite
}

# 静态兼容矩阵（#315）：只依赖已构建的客户端，不碰后端/数据库，可在 Playwright 容器里跑。
# 入口通过 E2E_BASE_URL 交给 Playwright，cookie 绑定同一来源（tests/e2e/helpers/base-url.ts）。
compat_matrix() {
  local origin=${1:-$E2E_ORIGIN}
  local -a project_args=()
  local project
  for project in $COMPAT_PROJECTS; do
    project_args+=("--project=$project")
  done
  # mock 矩阵的 reporter 由配置决定；这里显式加 JSON/JUnit，证据可归档。
  local reporters='list,json,junit'
  local started ended seconds
  started=$(date +%s)
  say "开始：compat: mock matrix（${origin}${COMPAT_PROJECTS:+；projects=$COMPAT_PROJECTS}）"
  (
    cd "$web_dir"
    PLAYWRIGHT_JSON_OUTPUT_NAME=test-results/compatibility/report.json \
      PLAYWRIGHT_JUNIT_OUTPUT_NAME=test-results/compatibility/report.xml \
      E2E_BASE_URL="$origin" npx playwright test --reporter="$reporters" \
      ${project_args[@]+"${project_args[@]}"}
  )
  ended=$(date +%s)
  seconds=$((ended - started))
  printf '%s\t%s\t%s\n' "$(date +%Y-%m-%dT%H:%M:%S)" "compat: mock matrix" "$seconds" >> "$timings"
  say "完成：compat: mock matrix（${seconds}s）"

  # 先归档截图与控制台日志：后续套件会清理默认 outputDir（web/test-results）。
  mkdir -p "$OUT/compat"
  cp -a "$web_dir/test-results/compatibility/." "$OUT/compat/"
}

phase_compat() {
  preflight
  refresh_stack
  require_stack_origin
  compat_matrix "$E2E_ORIGIN"

  step "compat: e2e-stack" env DEMO_ORIGIN="$DEMO_ORIGIN" npm --prefix "$web_dir" run test:e2e:stack
  cp "$web_dir/tests/e2e-stack/test-results/e2e-stack/report.xml" "$OUT/compat/e2e-stack-junit.xml"
}

# 生产构建 + vite preview 起静态站点，跑兼容矩阵后收掉预览进程。
# 不依赖 Docker（Docker 只在真实栈 phase 里需要），供 CI 的 compat-* 并行 job 调用。
compat_preview_pid=

cleanup_compat_preview() {
  if [ -n "$compat_preview_pid" ] && kill -0 "$compat_preview_pid" 2> /dev/null; then
    kill "$compat_preview_pid" 2> /dev/null || true
    wait "$compat_preview_pid" 2> /dev/null || true
  fi
  compat_preview_pid=
}

wait_compat_preview() {
  local attempt
  for attempt in $(seq 1 60); do
    if curl -sf "$COMPAT_STATIC_ORIGIN" > /dev/null; then
      return 0
    fi
    sleep 1
  done
  die "vite preview 未在 ${COMPAT_STATIC_ORIGIN} 就绪"
}

phase_compat_static() {
  # 只需 Node 与已安装依赖；不要在这里要求 docker（Playwright 容器内没有 Docker）。
  mkdir -p "$OUT"
  [ -f "$timings" ] || printf 'time\tstep\tseconds\n' > "$timings"
  need node
  need curl
  [ -d "$web_dir/node_modules" ] || die "缺少 $web_dir/node_modules：先 cd $web_dir && npm ci"

  trap cleanup_compat_preview EXIT INT TERM
  step "compat-static: build:prod" npm --prefix "$web_dir" run build:prod
  # 与真实栈入口解耦：预览服务只服务 dist，不代理由 /dev-api 转发的后端请求。
  # 直接调本地 vite 可执行文件并用 exec 替换子 shell：kill 进程组里没有中间层，
  # 收尾不会留下一个继续占着 4173 的孤儿预览进程。
  (
    cd "$web_dir"
    exec ./node_modules/.bin/vite preview --host 127.0.0.1 --port "$COMPAT_STATIC_PORT" --strictPort
  ) &
  compat_preview_pid=$!
  say "vite preview pid=$compat_preview_pid → $COMPAT_STATIC_ORIGIN"
  wait_compat_preview
  compat_matrix "$COMPAT_STATIC_ORIGIN"
  cleanup_compat_preview
  trap - EXIT INT TERM
}

phase_ci_stack() {
  preflight
  reset_stack_volumes "ci-stack: down --volumes"
  # 整轮只构建一次；api/functional 通过 stack_built 跳过重复的 --build（#315）。
  bring_up_stack "ci-stack" all
  step "ci-stack: baseline-check" ./scripts/compose-baseline-check.sh
  step "ci-stack: demo-smoke" node scripts/compose-demo-smoke.mjs
  phase_api
  phase_functional
}

# 日常快速真栈验证（#315）：起栈可复用（带 --build 命中层缓存）→ 单轮接口 → 功能。
# phase_api / phase_functional 各自先重置考勤测试数据（#531），复用卷不再耗尽 alice 工作日。
phase_fast() {
  preflight
  refresh_stack
  API_ROUNDS=1 phase_api
  phase_functional
}

phase_all() {
  phase_clean
  phase_api
  phase_functional
  phase_perf
  phase_security
  phase_compat
  say "全流程完成；耗时汇总：$timings"
}

case "${1:-}" in
  clean) phase_clean ;;
  api) phase_api ;;
  functional) phase_functional ;;
  perf) phase_perf ;;
  security) phase_security ;;
  compat) phase_compat ;;
  compat-static) phase_compat_static ;;
  fast) phase_fast ;;
  ci-stack) phase_ci_stack ;;
  ci-security) phase_ci_security ;;
  all) phase_all ;;
  -h | --help | help) usage; exit 0 ;;
  *) usage; exit 2 ;;
esac

# verify 常在生成证据之前跑过；这里在每轮收尾立刻查体积/链接，避免超大证据到下一轮才红。
if [ -d "$OUT" ]; then
  step "evidence: check-docs" node "$web_dir/scripts/check-docs.mjs"
fi

say "耗时汇总：$timings"
