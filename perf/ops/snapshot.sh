#!/usr/bin/env bash
# 制作压测快照（#112 §5 / #646 PostgreSQL）：pg_dump（含 ACT_*/FLW_*）+ process-definitions 卷 + minio-data 卷。
# 先写临时目录再整体 rename 发布，失败时保留旧快照且不留下半成品。
# 用法：perf/ops/snapshot.sh
set -euo pipefail
cd "$(dirname "$0")/../.."

OUT=perf/snapshot
PARENT=$(dirname "$OUT")

die() {
  printf 'ERROR: %s\n' "$*" >&2
  exit 1
}

mkdir -p "$PARENT"
STAGING=""
OLD=""

cleanup() {
  exit_code=$?
  trap - EXIT INT TERM
  if [ -n "$STAGING" ] && [ -d "$STAGING" ]; then
    rm -rf "$STAGING"
  fi
  if [ -n "$OLD" ] && [ -d "$OLD" ] && [ ! -e "$OUT" ]; then
    mv "$OLD" "$OUT" 2> /dev/null || true
  fi
  exit "$exit_code"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

STAGING=$(mktemp -d "$PARENT/.snapshot-tmp.XXXXXX")

echo ">> pg_dump lingshu_oa"
# 凭据取容器内 POSTGRES_PASSWORD，不出现在命令行。
docker compose exec -T postgres sh -c \
  'PGPASSWORD="$POSTGRES_PASSWORD" exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --format=plain --no-owner --no-privileges --clean --if-exists' \
  | gzip > "$STAGING/postgres.sql.gz"

gzip -t "$STAGING/postgres.sql.gz" 2> /dev/null || die "pg_dump 产物不是有效的 gzip"
if ! gunzip -c "$STAGING/postgres.sql.gz" | tail -n 5 | grep -q '^-- PostgreSQL database dump complete'; then
  die "pg_dump 产物不完整（缺少 PostgreSQL database dump complete 标记）"
fi

echo ">> 打包 process-definitions 卷"
docker run --rm -v ${COMPOSE_PROJECT_NAME:-lingshu-oa}_process-definitions:/src:ro -v "$PWD/$STAGING":/out nginx:alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8 \
  tar czf /out/process-definitions.tgz -C /src .
[ -s "$STAGING/process-definitions.tgz" ] || die "process-definitions.tgz 为空"

echo ">> 打包 minio-data 卷"
docker run --rm -v ${COMPOSE_PROJECT_NAME:-lingshu-oa}_minio-data:/src:ro -v "$PWD/$STAGING":/out nginx:alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8 \
  tar czf /out/minio-data.tgz -C /src .
[ -s "$STAGING/minio-data.tgz" ] || die "minio-data.tgz 为空"

# 发布：旧目录先挪走，新目录整体 rename 到位；失败由 cleanup 恢复旧目录。
if [ -e "$OUT" ]; then
  OLD=$(mktemp -d "$PARENT/.snapshot-old.XXXXXX")
  rmdir "$OLD"
  mv "$OUT" "$OLD"
fi
if ! mv "$STAGING" "$OUT"; then
  die "快照发布失败"
fi
STAGING=""
if [ -n "$OLD" ]; then
  rm -rf "$OLD"
  OLD=""
fi

ls -lh "$OUT"
echo ">> 快照完成"
