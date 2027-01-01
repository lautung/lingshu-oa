#!/usr/bin/env bash
# 恢复压测快照（#112 §5 / #646 PostgreSQL）：先校验快照与 Docker/Compose 依赖，再 down -v →
# 恢复卷 → 起 postgres 导入 dump → 配置慢 SQL 文件日志并重启 postgres → 起全栈。
# 用法：perf/ops/restore.sh [慢日志文件名]   （默认 slow.log；每次运行换名可保留多轮证据）
# 环境变量：SKIP_BUILD=1 时 compose up 追加 --no-build；PostgreSQL 凭据由容器内
# POSTGRES_PASSWORD 提供，不出现在命令行。
set -euo pipefail
cd "$(dirname "$0")/../.."

SNAP=perf/snapshot
SLOW_LOG=${1:-slow.log}
SKIP_BUILD=${SKIP_BUILD:-0}
PROJECT_PREFIX=${COMPOSE_PROJECT_NAME:-lingshu-oa}
API_URL=${API_URL:-http://localhost:${SERVER_PORT:-8800}}

die() {
  printf 'ERROR: %s\n' "$*" >&2
  exit 1
}

# 慢日志文件名会被拼进 SQL 与容器内路径：只允许安全字符，拒绝注入与路径穿越。
case "$SLOW_LOG" in
  '' | *[!A-Za-z0-9._-]* | -* | *..*)
    die "非法慢日志文件名：${SLOW_LOG}（只允许字母数字与 ._-，不能以 - 开头或包含 ..）"
    ;;
esac
case "$SKIP_BUILD" in
  0 | 1) ;;
  *) die "SKIP_BUILD 只能是 0 或 1（得到：${SKIP_BUILD}）" ;;
esac

validate_snapshot() {
  local dir=$1 file
  [ -d "$dir" ] || die "快照目录不存在：${dir}（先运行 perf/ops/snapshot.sh）"
  for file in postgres.sql.gz process-definitions.tgz minio-data.tgz; do
    [ -f "$dir/$file" ] || die "快照缺少文件：${dir}/${file}"
    [ -s "$dir/$file" ] || die "快照文件为空：${dir}/${file}"
  done
  gzip -t "$dir/postgres.sql.gz" 2> /dev/null || die "postgres.sql.gz 不是有效的 gzip：${dir}/postgres.sql.gz"
  if ! gunzip -c "$dir/postgres.sql.gz" | tail -n 5 | grep -q '^-- PostgreSQL database dump complete'; then
    die "postgres.sql.gz 不完整（缺少 pg_dump database dump complete 标记）：${dir}/postgres.sql.gz"
  fi
  tar -tzf "$dir/process-definitions.tgz" > /dev/null 2>&1 \
    || die "process-definitions.tgz 不是有效的 tar.gz：${dir}/process-definitions.tgz"
  tar -tzf "$dir/minio-data.tgz" > /dev/null 2>&1 \
    || die "minio-data.tgz 不是有效的 tar.gz：${dir}/minio-data.tgz"
}

compose_up() {
  if [ "$SKIP_BUILD" = 1 ]; then
    docker compose up -d --no-build "$@"
  else
    docker compose up -d "$@"
  fi
}

# 任何删卷/重建动作之前先校验快照与本机依赖：失败时原数据卷必须原封不动。
validate_snapshot "$SNAP"
command -v docker > /dev/null 2>&1 || die "未找到 docker"
docker info > /dev/null 2>&1 || die "Docker 守护进程不可用"
docker compose version > /dev/null 2>&1 || die "docker compose 不可用"
docker compose config -q || die "docker compose 配置无效"

echo ">> down --volumes --remove-orphans"
if [ "${STACK_EXTERNAL:-0}" = "1" ]; then
  die "STACK_EXTERNAL=1：外部服务不可被测试重置（拒绝 down --volumes）"
fi
if [ -n "${COMPOSE_PROJECT_NAME:-}" ]; then
  node scripts/stack.mjs reset --purpose "${STACK_PURPOSE:-integration}" --volumes
else
  docker compose down --volumes --remove-orphans
fi

echo ">> 恢复卷"
docker volume create "${PROJECT_PREFIX}_process-definitions" > /dev/null
docker volume create "${PROJECT_PREFIX}_minio-data" > /dev/null
docker run --rm -v "${PROJECT_PREFIX}_process-definitions:/dst" -v "$PWD/$SNAP":/src:ro nginx:alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8 \
  sh -c 'tar xzf /src/process-definitions.tgz -C /dst'
# minio 以非 root 1001:0 运行（#535）：恢复的卷必须归 1001:0 所有，旧快照里的 root
# 属主文件也要一起改掉，否则 MinIO 新容器写不进 ${PROJECT_PREFIX}_minio-data。
docker run --rm -v "${PROJECT_PREFIX}_minio-data:/dst" -v "$PWD/$SNAP":/src:ro nginx:alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8 \
  sh -c 'tar xzf /src/minio-data.tgz -C /dst && chown -R 1001:0 /dst'

echo ">> 起 postgres 并导入快照"
compose_up postgres
attempt=0
until docker compose exec -T postgres sh -c \
  'pg_isready -h 127.0.0.1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > /dev/null 2>&1; do
  attempt=$((attempt + 1))
  if [ "$attempt" -ge 90 ]; then
    die "PostgreSQL 未在 180 秒内就绪"
  fi
  sleep 2
done
gunzip -c "$SNAP/postgres.sql.gz" \
  | docker compose exec -T postgres sh -c \
    'PGPASSWORD="$POSTGRES_PASSWORD" exec psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'

echo ">> 配置慢 SQL 文件日志（$SLOW_LOG, >0.1s）"
# logging_collector 需要重启生效；此时只起了 postgres，重启后再拉起全栈。
# SLOW_LOG 已在前面校验为安全字符，且不含单引号/百分号，可直接作为 SQL 字面量；
# 每条 ALTER SYSTEM 单独一个 psql -c，避免 ALTER SYSTEM 落在多语句事务块里报错。
docker compose exec -T postgres sh -c \
  'for s in "$@"; do PGPASSWORD="$POSTGRES_PASSWORD" psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "$s" > /dev/null || exit 1; done' \
  sh \
  "ALTER SYSTEM SET logging_collector = on" \
  "ALTER SYSTEM SET log_directory = 'log'" \
  "ALTER SYSTEM SET log_filename = '$SLOW_LOG'" \
  "ALTER SYSTEM SET log_min_duration_statement = 100" \
  "ALTER SYSTEM SET log_line_prefix = '%m [%p] '" \
  "SELECT pg_reload_conf()"
docker compose restart postgres > /dev/null

echo ">> 起全栈（--wait 等后端就绪）"
compose_up --wait

echo ">> 等待 /actuator/health UP"
attempt=0
until curl -sf "${API_URL}/actuator/health" | grep -q '"status":"UP"'; do
  attempt=$((attempt + 1))
  if [ "$attempt" -ge 90 ]; then
    die "后端 /actuator/health 未在 180 秒内 UP"
  fi
  sleep 2
done
echo ">> 恢复完成"
