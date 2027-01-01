#!/usr/bin/env bash
# 一档压测的完整执行器（#112 §5 协议）：restore → 停 client → observe → k6 →
# **当档拷出慢日志与行数** → 启 client。每档一条命令，结果文件都以 <name> 区分。
#
# 用法：perf/ops/round.sh <name> [tier] [script]
#   name   轮次名（如 baseline-1、attachment-1；只允许字母数字与 ._-）
#   tier   k6 TIER：smoke / baseline / mid / stress（默认 baseline；附件档忽略）
#   script 默认 perf/mixed.js；附件档传 perf/attachment.js（脚本自动注入 S3_PUBLIC_ENDPOINT 覆写）
#   OBS_SECONDS 可覆盖 docker stats 采样秒数（默认按档位推断）
#   SKIP_BUILD=1 时 compose up 追加 --no-build 并透传给 restore.sh
#
# 为什么必须在当档收尾取证：每档 restore.sh 都会 down -v 重建数据卷，
# 慢日志随卷销毁；整轮结束后再拷只能看到最后一档（2026-10-30 #147 复跑重犯 #124 的教训）。
set -euo pipefail
cd "$(dirname "$0")/../.."

die() {
  printf 'ERROR: %s\n' "$*" >&2
  exit 2
}

NAME=${1:?用法: perf/ops/round.sh <name> [tier] [script]}
TIER=${2:-baseline}
SCRIPT=${3:-perf/mixed.js}
SKIP_BUILD=${SKIP_BUILD:-0}
COMPOSE_WAIT_TIMEOUT=${COMPOSE_WAIT_TIMEOUT:-300}

case "$NAME" in
  '' | *[!A-Za-z0-9._-]* | -* | *..*)
    die "非法轮次名：${NAME}（只允许字母数字与 ._-，不能以 - 开头或包含 ..）"
    ;;
esac
case "$SKIP_BUILD" in
  0 | 1) ;;
  *) die "SKIP_BUILD 只能是 0 或 1（得到：${SKIP_BUILD}）" ;;
esac
case "$COMPOSE_WAIT_TIMEOUT" in
  '' | *[!0-9]*) die "COMPOSE_WAIT_TIMEOUT 必须是正整数秒（得到：${COMPOSE_WAIT_TIMEOUT}）" ;;
esac
if [ "$COMPOSE_WAIT_TIMEOUT" -le 0 ]; then
  die "COMPOSE_WAIT_TIMEOUT 必须是正整数秒（得到：${COMPOSE_WAIT_TIMEOUT}）"
fi
case "$SCRIPT" in
  *$'\n'* | *$'\r'*) die "压测脚本路径不能包含换行符" ;;
esac
if [ ! -f "$SCRIPT" ] || [ ! -r "$SCRIPT" ]; then
  die "压测脚本不存在或不可读：${SCRIPT}"
fi

# 参数顺序是 <name> 在前：误把档位名当 name 传会静默跑错档并且文件名全错，这里立刻拒绝。
case "$TIER" in
  smoke | baseline | mid | stress) ;;
  *)
    echo "未知 TIER: ${TIER}（可选 smoke/baseline/mid/stress；第 1 个参数是轮次名）" >&2
    exit 2
    ;;
esac

ATTACHMENT=0
case "$SCRIPT" in *attachment.js) ATTACHMENT=1 ;; esac
if [ -n "${OBS_SECONDS:-}" ]; then
  case "$OBS_SECONDS" in
    *[!0-9]*) die "OBS_SECONDS 必须是非负整数（得到：${OBS_SECONDS}）" ;;
  esac
  OBS=$OBS_SECONDS
elif [ "$ATTACHMENT" = 1 ]; then
  OBS=240
else
  case "$TIER" in
    smoke) OBS=60 ;;
    mid) OBS=300 ;;
    stress) OBS=540 ;;
    *) OBS=420 ;;
  esac
fi

export SKIP_BUILD
R=perf/results
mkdir -p "$R"

OVERRIDE=compose.override.yaml
OVERRIDE_BACKUP=""
OVERRIDE_REPLACED=0
OVERRIDE_RESTART=0
CLIENT_STOPPED=0
OBS_PID=""

restore_override() {
  if [ "$OVERRIDE_REPLACED" = 1 ]; then
    rm -f -- "$OVERRIDE"
    if [ -n "$OVERRIDE_BACKUP" ]; then
      if [ -f "$OVERRIDE_BACKUP" ]; then
        mv -- "$OVERRIDE_BACKUP" "$OVERRIDE"
      fi
      OVERRIDE_BACKUP=""
    fi
    OVERRIDE_REPLACED=0
  elif [ -n "$OVERRIDE_BACKUP" ]; then
    rm -f -- "$OVERRIDE_BACKUP"
    OVERRIDE_BACKUP=""
  fi
}

# 恢复用户 override 后按需重启受影响的 compose 服务（含被停掉的 client），并等健康检查。
# 超时与失败都必须给出明确提示；正常路径与异常退出路径共用这一条。
restore_override_and_restart() {
  local needs_restart=0
  if [ "$OVERRIDE_REPLACED" = 1 ] && [ "$OVERRIDE_RESTART" = 1 ]; then
    needs_restart=1
  fi
  restore_override
  OVERRIDE_RESTART=0
  if [ "$needs_restart" = 1 ]; then
    printf '>> [%s] 恢复 compose 配置并重启受影响服务（compose up --wait，超时 %ss）\n' \
      "$(date +%H:%M:%S)" "$COMPOSE_WAIT_TIMEOUT"
    if compose_up --wait --wait-timeout "$COMPOSE_WAIT_TIMEOUT"; then
      CLIENT_STOPPED=0
    else
      printf 'ERROR: 恢复 compose.override.yaml 后重启服务失败（超时或健康检查未通过，%ss）；请人工执行 docker compose up -d --wait 核对\n' \
        "$COMPOSE_WAIT_TIMEOUT" >&2
      return 1
    fi
  fi
  return 0
}

cleanup() {
  exit_code=$?
  trap - EXIT INT TERM
  if [ -n "$OBS_PID" ]; then
    kill "$OBS_PID" 2> /dev/null || true
    OBS_PID=""
  fi
  if ! restore_override_and_restart; then
    if [ "$exit_code" = 0 ]; then
      exit_code=1
    fi
  fi
  if [ "$CLIENT_STOPPED" = 1 ]; then
    printf '>> [%s] 恢复 client 服务（compose up --wait，超时 %ss）\n' \
      "$(date +%H:%M:%S)" "$COMPOSE_WAIT_TIMEOUT"
    if compose_up --wait --wait-timeout "$COMPOSE_WAIT_TIMEOUT" client; then
      CLIENT_STOPPED=0
    else
      printf 'ERROR: 恢复 client 服务失败（超时或健康检查未通过，%ss）；请人工执行 docker compose up -d client 核对\n' \
        "$COMPOSE_WAIT_TIMEOUT" >&2
      if [ "$exit_code" = 0 ]; then
        exit_code=1
      fi
    fi
  fi
  exit "$exit_code"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# 附件档需要临时覆盖 compose.override.yaml：先备份用户原有文件（若有），退出/异常时恢复。
backup_override() {
  if [ -e "$OVERRIDE" ]; then
    [ -f "$OVERRIDE" ] || die "${OVERRIDE} 不是普通文件，拒绝覆盖"
    local tmp_base=${TMPDIR:-/tmp}
    tmp_base=${tmp_base%/}
    OVERRIDE_BACKUP=$(mktemp "$tmp_base/lingshu-override.XXXXXX") || die "无法创建 override 备份"
    cp -- "$OVERRIDE" "$OVERRIDE_BACKUP" || die "备份 ${OVERRIDE} 失败"
  fi
  OVERRIDE_REPLACED=1
  if ! cat > "$OVERRIDE" <<YAML
services:
  lingshu-oa-server:
    environment:
      S3_PUBLIC_ENDPOINT: http://host.docker.internal:${S3_PORT:-9000}
YAML
  then
    die "写入临时 ${OVERRIDE} 失败"
  fi
  OVERRIDE_RESTART=1
}

compose_up() {
  if [ "$SKIP_BUILD" = 1 ]; then
    docker compose up -d --no-build "$@"
  else
    docker compose up -d "$@"
  fi
}

echo ">> [$(date +%H:%M:%S)] restore（慢日志 slow-$NAME.log）"
perf/ops/restore.sh "slow-$NAME.log" | tee "$R/restore-$NAME.log"

if [ "$ATTACHMENT" = 1 ]; then
  # 预签名 URL 的 host 参与签名，不能用改写 host 的方式换地址：把公网端点指到容器可达地址。
  backup_override
  compose_up --wait lingshu-oa-server
fi

echo ">> [$(date +%H:%M:%S)] k6 TIER=$TIER <- $SCRIPT"
docker compose stop client > /dev/null
CLIENT_STOPPED=1
perf/ops/observe.sh "$NAME" "$OBS" > "$R/observe-$NAME.log" 2>&1 &
OBS_PID=$!
docker run --rm -i -w /results -v "$PWD/$R:/results" grafana/k6:2.3.0@sha256:2dd4756ec6e14e62778916e1eb850108e4b499304c02df56760fa0bdb0fba0b8 run \
  -e PERF_BASE=http://host.docker.internal:${SERVER_PORT:-8800} -e TIER="$TIER" \
  -e SUMMARY_NAME="$NAME" - < "$SCRIPT" 2>&1 | tee "$R/$NAME.txt"
wait "$OBS_PID" 2> /dev/null || true
OBS_PID=""
docker compose start client > /dev/null
CLIENT_STOPPED=0

if [ "$ATTACHMENT" = 1 ]; then
  restore_override_and_restart
fi

echo ">> [$(date +%H:%M:%S)] 当档取证：行数 / 慢日志 / stats"
perf/ops/row-counts.sh > "$R/rows-$NAME.txt" 2>&1 || true
docker compose exec -T postgres sh -c 'cat "/var/lib/postgresql/data/log/$1" 2>/dev/null' sh "slow-$NAME.log" \
  > "$R/slow-$NAME.log" 2> /dev/null || true
gzip -f "$R/stats-$NAME.csv" 2> /dev/null || true
echo ">> [$(date +%H:%M:%S)] 完成：$R/$NAME.txt / slow-$NAME.log / rows-$NAME.txt"
