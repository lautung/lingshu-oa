#!/usr/bin/env bash
# Flowable 8 切库演练：确认无审批中实例后，可选一致性备份并 DROP 全部 ACT_% / FLW_% 引擎表。
# 不改 oa_* / sys_*，不改审批模板状态。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
DRY_RUN=0
BACKUP_DIR=""
ENGINE_TABLES=()
TEMP_DIR=""
MYSQL_CNF=""
LOCK_PID=""
LOCK_FD_OPEN=0
BACKUP_PARTIAL=""

usage() {
  cat <<'EOF'
Flowable 8 切库演练：确认无审批中实例后，可选一致性备份并 DROP 全部 ACT_% / FLW_% 引擎表。
不改 oa_* / sys_*，不改审批模板状态。
用法：
  ./flowable8-cutover.sh              # 维护锁 + 闸门 + DROP
  ./flowable8-cutover.sh --backup-dir /tmp/act-backup
  ./flowable8-cutover.sh --dry-run
环境变量：MYSQL_HOST MYSQL_PORT MYSQL_USER MYSQL_PASSWORD MYSQL_DATABASE
说明：
  - 非 dry-run 先对 oa_process / oa_process_record 加 WRITE 锁，阻塞新审批写入；
    备份后、DROP 前在持锁会话内二次确认无在途审批，失败或中断由退出清理释放锁。
  - 凭据写入 chmod 600 的临时 --defaults-extra-file，退出时删除，不出现在命令行。
EOF
}

cleanup() {
  exit_code=$?
  trap - EXIT INT TERM
  if [[ "${LOCK_FD_OPEN}" -eq 1 ]]; then
    if [[ -n "${LOCK_PID}" ]] && kill -0 "${LOCK_PID}" 2>/dev/null; then
      printf 'UNLOCK TABLES;\n' >&9 2>/dev/null || true
    fi
    exec 9>&- 2>/dev/null || true
    LOCK_FD_OPEN=0
  fi
  if [[ -n "${LOCK_PID}" ]]; then
    if kill -0 "${LOCK_PID}" 2>/dev/null; then
      for _ in 1 2 3 4 5; do
        if ! kill -0 "${LOCK_PID}" 2>/dev/null; then break; fi
        sleep 0.1 2>/dev/null || sleep 1
      done
      kill "${LOCK_PID}" 2>/dev/null || true
    fi
    wait "${LOCK_PID}" 2>/dev/null || true
    LOCK_PID=""
  fi
  if [[ -n "${BACKUP_PARTIAL}" ]]; then
    rm -f "${BACKUP_PARTIAL}" 2>/dev/null || true
    BACKUP_PARTIAL=""
  fi
  if [[ -n "${TEMP_DIR}" ]]; then
    rm -rf "${TEMP_DIR}" 2>/dev/null || true
    TEMP_DIR=""
  fi
  exit "${exit_code}"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) DRY_RUN=1; shift ;;
    --backup-dir)
      if [[ $# -lt 2 || -z "${2:-}" ]]; then
        echo "参数错误：--backup-dir 缺少目录值" >&2
        usage >&2
        exit 1
      fi
      BACKUP_DIR="$2"
      shift 2
      ;;
    -h|--help) usage; exit 0 ;;
    *) echo "未知参数: $1" >&2; usage >&2; exit 1 ;;
  esac
done

MYSQL_HOST="${MYSQL_HOST:-127.0.0.1}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_USER="${MYSQL_USER:-root}"
MYSQL_PASSWORD="${MYSQL_PASSWORD:-root}"
MYSQL_DATABASE="${MYSQL_DATABASE:-lingshu_oa}"

reject_newlines() {
  case "$1" in
    *$'\n'*|*$'\r'*)
      echo "切库停止：${2} 不能包含换行符" >&2
      exit 1
      ;;
  esac
}

reject_newlines "${MYSQL_HOST}" "MYSQL_HOST"
reject_newlines "${MYSQL_PORT}" "MYSQL_PORT"
reject_newlines "${MYSQL_USER}" "MYSQL_USER"
reject_newlines "${MYSQL_PASSWORD}" "MYSQL_PASSWORD"
if ! [[ "${MYSQL_PORT}" =~ ^[0-9]+$ ]]; then
  echo "切库停止：MYSQL_PORT 必须是数字（得到：${MYSQL_PORT}）" >&2
  exit 1
fi

if ! command -v mysql >/dev/null 2>&1; then
  echo "切库停止：未找到 mysql 客户端" >&2
  exit 1
fi
if [[ "${DRY_RUN}" -eq 0 && -n "${BACKUP_DIR}" ]] && ! command -v mysqldump >/dev/null 2>&1; then
  echo "切库停止：指定了 --backup-dir 但未找到 mysqldump" >&2
  exit 1
fi

escape_cnf_value() {
  printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'
}

write_mysql_cnf() {
  TEMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/flowable8-cutover.XXXXXX")"
  chmod 700 "${TEMP_DIR}"
  MYSQL_CNF="${TEMP_DIR}/client.cnf"
  (
    umask 077
    {
      printf '[client]\n'
      printf 'host="%s"\n' "$(escape_cnf_value "${MYSQL_HOST}")"
      printf 'port="%s"\n' "${MYSQL_PORT}"
      printf 'user="%s"\n' "$(escape_cnf_value "${MYSQL_USER}")"
      printf 'password="%s"\n' "$(escape_cnf_value "${MYSQL_PASSWORD}")"
    } > "${MYSQL_CNF}"
    chmod 600 "${MYSQL_CNF}"
  )
}

mysql_cli() {
  mysql --defaults-extra-file="${MYSQL_CNF}" --database="${MYSQL_DATABASE}" \
    --batch --raw --skip-column-names "$@"
}

require_count() {
  value="$1"
  label="$2"
  if ! [[ "${value}" =~ ^[0-9]+$ ]]; then
    echo "切库停止：无法解析${label}（得到：${value}）" >&2
    exit 1
  fi
}

check_dry_run_gate() {
  local in_progress
  in_progress="$(mysql_cli -e "SELECT COUNT(*) FROM oa_process WHERE status=1 AND is_deleted=0;")"
  require_count "${in_progress}" " oa_process 在途审批数"
  if [[ "${in_progress}" -gt 0 ]]; then
    echo "切库停止：oa_process 仍有 ${in_progress} 条审批中（status=1）" >&2
    exit 1
  fi
  echo "硬前提通过：oa_process.status=1 为 0 条"
}

load_engine_tables() {
  local raw table
  raw="$(mysql_cli -e "
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND (TABLE_NAME LIKE 'ACT\\_%' ESCAPE '\\\\' OR TABLE_NAME LIKE 'FLW\\_%' ESCAPE '\\\\')
ORDER BY TABLE_NAME;
")"
  ENGINE_TABLES=()
  while IFS= read -r table; do
    if [[ -z "${table}" ]]; then
      continue
    fi
    if ! [[ "${table}" =~ ^(ACT|FLW)_[A-Za-z0-9_]+$ ]]; then
      echo "切库停止：引擎表名不符合白名单 ^(ACT|FLW)_[A-Za-z0-9_]+\$：${table}" >&2
      exit 1
    fi
    ENGINE_TABLES+=("${table}")
  done <<< "${raw}"
}

wait_for_lock_marker() {
  local marker="$1"
  local attempts=0
  while [[ "${attempts}" -lt 100 ]]; do
    if grep -qxF "${marker}" "${LOCK_OUT}" 2>/dev/null; then
      if grep -q '^ERROR ' "${LOCK_OUT}" 2>/dev/null; then
        echo "切库停止：维护锁会话报错" >&2
        sed -n '1,40p' "${LOCK_OUT}" >&2 || true
        return 1
      fi
      return 0
    fi
    if ! kill -0 "${LOCK_PID}" 2>/dev/null; then
      echo "切库停止：维护锁会话提前退出" >&2
      sed -n '1,40p' "${LOCK_OUT}" >&2 || true
      return 1
    fi
    sleep 0.1 2>/dev/null || sleep 1
    attempts=$((attempts + 1))
  done
  echo "切库停止：等待维护锁会话响应超时" >&2
  return 1
}

lock_session_send() {
  if ! printf '%s\n' "$1" >&9; then
    echo "切库停止：维护锁会话不可写" >&2
    exit 1
  fi
}

lock_session_value() {
  local prefix="$1"
  if grep -F "${prefix}" "${LOCK_OUT}" >/dev/null 2>&1; then
    grep -F "${prefix}" "${LOCK_OUT}" | tail -n 1 | sed "s/^${prefix}//"
  else
    printf '\n'
  fi
}

start_maintenance_lock() {
  LOCK_FIFO="${TEMP_DIR}/lock.fifo"
  LOCK_OUT="${TEMP_DIR}/lock.out"
  mkfifo "${LOCK_FIFO}"
  : > "${LOCK_OUT}"
  mysql --defaults-extra-file="${MYSQL_CNF}" --database="${MYSQL_DATABASE}" \
    --batch --raw --skip-column-names --unbuffered < "${LOCK_FIFO}" > "${LOCK_OUT}" 2>&1 &
  LOCK_PID=$!
  exec 9>"${LOCK_FIFO}"
  LOCK_FD_OPEN=1
  lock_session_send "LOCK TABLES \`oa_process\` WRITE, \`oa_process_record\` WRITE; SELECT '__LOCK_ACQUIRED__';"
  wait_for_lock_marker "__LOCK_ACQUIRED__" || exit 1
  echo "维护锁已获取：已锁定 oa_process / oa_process_record（审批写入被阻塞）"
}

lock_gate_check() {
  local marker="$1"
  local prefix="$2"
  local label="$3"
  local count
  lock_session_send "SELECT CONCAT('${prefix}', COUNT(*)) FROM oa_process WHERE status=1 AND is_deleted=0; SELECT '${marker}';"
  wait_for_lock_marker "${marker}" || exit 1
  count="$(lock_session_value "${prefix}")"
  require_count "${count}" "${label}"
  if [[ "${count}" -gt 0 ]]; then
    echo "切库停止：${label}：oa_process 仍有 ${count} 条审批中（status=1）" >&2
    exit 1
  fi
  printf '%s\n' "${count}"
}

verify_backup_file() {
  local file="$1"
  if [[ ! -s "${file}" ]]; then
    echo "切库停止：备份文件为空，未执行 DROP" >&2
    return 1
  fi
  if ! tail -n 5 "${file}" | grep -q '^-- Dump completed'; then
    echo "切库停止：备份文件缺少 Dump completed 完整性标记，未执行 DROP" >&2
    return 1
  fi
  return 0
}

backup_engine_tables() {
  if ! command -v mysqldump >/dev/null 2>&1; then
    echo "切库停止：指定了 --backup-dir 但未找到 mysqldump" >&2
    exit 1
  fi
  mkdir -p "${BACKUP_DIR}"
  BACKUP_FILE="${BACKUP_DIR}/act-flw-$(date +%Y%m%d%H%M%S).sql"
  BACKUP_PARTIAL="${BACKUP_FILE}.part"
  echo "备份引擎表到 ${BACKUP_FILE}（一致性快照；此备份不得再被 Flowable 连接）"
  if ! mysqldump --defaults-extra-file="${MYSQL_CNF}" --single-transaction --skip-lock-tables --quick \
    "${MYSQL_DATABASE}" "${ENGINE_TABLES[@]}" > "${BACKUP_PARTIAL}"; then
    echo "切库停止：mysqldump 失败，未执行 DROP" >&2
    rm -f "${BACKUP_PARTIAL}"
    BACKUP_PARTIAL=""
    exit 1
  fi
  if ! verify_backup_file "${BACKUP_PARTIAL}"; then
    rm -f "${BACKUP_PARTIAL}"
    BACKUP_PARTIAL=""
    exit 1
  fi
  mv "${BACKUP_PARTIAL}" "${BACKUP_FILE}"
  BACKUP_PARTIAL=""
  echo "备份完成并校验通过：${BACKUP_FILE}"
}

write_mysql_cnf

if [[ "${DRY_RUN}" -eq 1 ]]; then
  check_dry_run_gate
  load_engine_tables
  if [[ "${#ENGINE_TABLES[@]}" -eq 0 ]]; then
    echo "没有 ACT_% / FLW_% 引擎表可 DROP（空库或已切过）。可以继续以 Flowable 8 启动建表。"
    exit 0
  fi
  echo "将 DROP 的引擎表："
  printf '%s\n' "${ENGINE_TABLES[@]}"
  echo "dry-run：未执行 DROP"
  exit 0
fi

start_maintenance_lock
lock_gate_check "__CUTOVER_INITIAL_DONE__" "__CUTOVER_IN_PROGRESS__=" "初始检查" >/dev/null
echo "硬前提通过：oa_process.status=1 为 0 条"

load_engine_tables
if [[ "${#ENGINE_TABLES[@]}" -eq 0 ]]; then
  echo "没有 ACT_% / FLW_% 引擎表可 DROP（空库或已切过）。可以继续以 Flowable 8 启动建表。"
  exit 0
fi

echo "将 DROP 的引擎表："
printf '%s\n' "${ENGINE_TABLES[@]}"

if [[ -n "${BACKUP_DIR}" ]]; then
  backup_engine_tables
fi

lock_gate_check "__CUTOVER_RECHECK_DONE__" "__CUTOVER_RECHECK__=" "二次确认" >/dev/null
echo "二次确认通过：DROP 前 oa_process.status=1 仍为 0 条"

DROP_SQL="SET FOREIGN_KEY_CHECKS=0;"
for table in "${ENGINE_TABLES[@]}"; do
  DROP_SQL="${DROP_SQL} DROP TABLE IF EXISTS \`${table}\`;"
done
DROP_SQL="${DROP_SQL} SET FOREIGN_KEY_CHECKS=1;"

mysql_cli -e "${DROP_SQL}"
echo "已 DROP 全部 ACT_% / FLW_% 引擎表。oa_* / sys_* 未改动。"
echo "下一步见 ${SCRIPT_DIR}/flowable8-cutover.md"
