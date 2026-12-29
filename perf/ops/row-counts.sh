#!/usr/bin/env bash
# 压测前后的表行数（#112 §6）。用法：perf/ops/row-counts.sh
# MySQL 凭据由容器内 MYSQL_ROOT_PASSWORD 提供，不出现在命令行。
set -euo pipefail
cd "$(dirname "$0")/../.."

if [ "$#" -gt 0 ]; then
  printf 'ERROR: row-counts.sh 不接受参数（得到 %d 个）\n' "$#" >&2
  exit 2
fi
command -v docker > /dev/null 2>&1 || {
  printf 'ERROR: 未找到 docker\n' >&2
  exit 1
}

SQL="SELECT 'oa_process', COUNT(*) FROM \`lingshu_oa\`.oa_process
UNION ALL SELECT 'oa_process_record', COUNT(*) FROM \`lingshu_oa\`.oa_process_record
UNION ALL SELECT 'ACT_RU_TASK', COUNT(*) FROM \`lingshu_oa\`.ACT_RU_TASK
UNION ALL SELECT 'ACT_RU_IDENTITYLINK', COUNT(*) FROM \`lingshu_oa\`.ACT_RU_IDENTITYLINK
UNION ALL SELECT 'ACT_HI_TASKINST', COUNT(*) FROM \`lingshu_oa\`.ACT_HI_TASKINST
UNION ALL SELECT 'ACT_HI_PROCINST', COUNT(*) FROM \`lingshu_oa\`.ACT_HI_PROCINST
UNION ALL SELECT 'ACT_HI_ACTINST', COUNT(*) FROM \`lingshu_oa\`.ACT_HI_ACTINST
UNION ALL SELECT 'ACT_GE_BYTEARRAY', COUNT(*) FROM \`lingshu_oa\`.ACT_GE_BYTEARRAY;"

docker compose exec -T mysql sh -c \
  'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -B -e "$1"' sh "$SQL"
