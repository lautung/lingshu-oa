#!/usr/bin/env node
// server/sql/flowable8-cutover.sh 的离线行为自测（#528）。
//
// 用 stub mysql / mysqldump 替代真实数据库，验证：
// - 非 dry-run 先持维护锁（阻塞新审批写入）覆盖检查→备份→二次确认→DROP，失败/中断释放锁
// - mysqldump 带 --single-transaction，备份文件非空且含 Dump completed 标记，校验失败不 DROP
// - 表名按 ^(ACT|FLW)_[A-Za-z0-9_]+$ 白名单校验，拒绝注入与通配
// - 凭据走 chmod 600 的临时 --defaults-extra-file，不出现在 mysql/mysqldump 命令行且退出即删
import { spawnSync } from 'node:child_process'
import {
  chmodSync,
  copyFileSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  rmSync,
  statSync,
  writeFileSync,
} from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const realScript = resolve(repoRoot, 'server/sql/flowable8-cutover.sh')
const realScriptText = readFileSync(realScript, 'utf8')

function writeExecutable(filePath, content) {
  mkdirSync(dirname(filePath), { recursive: true })
  writeFileSync(filePath, content, 'utf8')
  chmodSync(filePath, 0o755)
}

function createSandbox() {
  const root = mkdtempSync(join(tmpdir(), 'flowable8-cutover-selftest-'))
  const binDir = join(root, 'bin')
  const scriptDir = join(root, 'server/sql')
  const log = join(root, 'calls.log')
  mkdirSync(binDir, { recursive: true })
  mkdirSync(scriptDir, { recursive: true })
  copyFileSync(realScript, join(scriptDir, 'flowable8-cutover.sh'))
  chmodSync(join(scriptDir, 'flowable8-cutover.sh'), 0o755)

  writeExecutable(
    join(binDir, 'mysql'),
    `#!/usr/bin/env bash
set -u
args="$(printf '%s' "$*" | tr '\\n' ' ')"
printf 'mysql|%s\\n' "\${args}" >> "$CUTOVER_LOG"
cnf=''
for arg in "$@"; do
  case "\${arg}" in
    --defaults-extra-file=*) cnf="\${arg#--defaults-extra-file=}" ;;
  esac
done
if [[ -n "\${cnf}" && -f "\${cnf}" ]]; then
  mode=$(stat -c '%a' "\${cnf}" 2>/dev/null || stat -f '%Lp' "\${cnf}" 2>/dev/null || echo unknown)
  printf 'cnf|%s|%s\\n' "\${mode}" "\${cnf}" >> "$CUTOVER_LOG"
fi
if [[ " $* " == *" --unbuffered "* ]]; then
  printf 'lock-session-start\\n' >> "$CUTOVER_LOG"
  while IFS= read -r line; do
    printf 'lock-session|%s\\n' "\${line}" >> "$CUTOVER_LOG"
    case "\${line}" in
      *"LOCK TABLES"*)
        printf '__LOCK_ACQUIRED__\\n'
        ;;
      *CUTOVER_IN_PROGRESS*)
        printf '__CUTOVER_IN_PROGRESS__=%s\\n' "\${CUTOVER_INITIAL:-0}"
        printf '__CUTOVER_INITIAL_DONE__\\n'
        ;;
      *CUTOVER_RECHECK*)
        printf '__CUTOVER_RECHECK__=%s\\n' "\${CUTOVER_RECHECK:-0}"
        printf '__CUTOVER_RECHECK_DONE__\\n'
        ;;
    esac
  done
  exit 0
fi
query=''
prev=''
for arg in "$@"; do
  if [[ "\${prev}" == '-e' ]]; then query="\${arg}"; fi
  prev="\${arg}"
done
case "\${query}" in
  *information_schema.TABLES*)
    printf '%b\\n' "\${CUTOVER_TABLES:-}"
    ;;
  *"SELECT COUNT(*) FROM oa_process"*)
    printf '%s\\n' "\${CUTOVER_DRYRUN_IN_PROGRESS:-\${CUTOVER_INITIAL:-0}}"
    ;;
  *"DROP TABLE"*)
    printf 'drop|%s\\n' "$(printf '%s' "\${query}" | tr '\\n' ' ')" >> "$CUTOVER_LOG"
    ;;
esac
exit 0
`,
  )

  writeExecutable(
    join(binDir, 'mysqldump'),
    `#!/usr/bin/env bash
set -u
args="$(printf '%s' "$*" | tr '\\n' ' ')"
printf 'mysqldump|%s\\n' "\${args}" >> "$CUTOVER_LOG"
cnf=''
for arg in "$@"; do
  case "\${arg}" in
    --defaults-extra-file=*) cnf="\${arg#--defaults-extra-file=}" ;;
  esac
done
if [[ -n "\${cnf}" ]]; then
  if [[ -f "\${cnf}" ]]; then
    mode=$(stat -c '%a' "\${cnf}" 2>/dev/null || stat -f '%Lp' "\${cnf}" 2>/dev/null || echo unknown)
    printf 'cnf|%s|%s\\n' "\${mode}" "\${cnf}" >> "$CUTOVER_LOG"
  else
    printf 'cnf-missing|%s\\n' "\${cnf}" >> "$CUTOVER_LOG"
  fi
fi
case "\${CUTOVER_DUMP_MODE:-ok}" in
  fail)
    printf 'CREATE TABLE partial;\\n'
    exit 2
    ;;
  empty)
    exit 0
    ;;
  nofooter)
    printf 'CREATE TABLE \`ACT_RU_TASK\` (\`id\` int);\\n'
    exit 0
    ;;
  *)
    printf -- '-- MySQL dump 10.13\\n'
    printf 'CREATE TABLE \`ACT_RU_TASK\` (\`id\` int);\\n'
    printf -- '-- Dump completed on 2026-12-28 12:00:00\\n'
    exit 0
    ;;
esac
`,
  )

  return {
    root,
    binDir,
    backupDir: join(root, 'backup'),
    script: join(scriptDir, 'flowable8-cutover.sh'),
    log,
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

function runCutover(sandbox, args = [], extraEnv = {}) {
  writeFileSync(sandbox.log, '')
  const baseEnv = { ...process.env }
  for (const key of [
    'MYSQL_HOST',
    'MYSQL_PORT',
    'MYSQL_USER',
    'MYSQL_PASSWORD',
    'MYSQL_DATABASE',
    'MYSQL_PWD',
  ]) {
    delete baseEnv[key]
  }
  const result = spawnSync(sandbox.script, args, {
    cwd: sandbox.root,
    encoding: 'utf8',
    env: {
      ...baseEnv,
      PATH: `${sandbox.binDir}:${process.env.PATH}`,
      CUTOVER_LOG: sandbox.log,
      MYSQL_HOST: '127.0.0.1',
      MYSQL_PORT: '3306',
      MYSQL_USER: 'cutover',
      MYSQL_PASSWORD: 'selftest-secret',
      MYSQL_DATABASE: 'lingshu_oa',
      CUTOVER_TABLES: 'ACT_RU_TASK\nFLW_RU_BATCH',
      CUTOVER_INITIAL: '0',
      CUTOVER_RECHECK: '0',
      CUTOVER_DUMP_MODE: 'ok',
      ...extraEnv,
    },
  })
  const logLines = readFileSync(sandbox.log, 'utf8').split('\n').filter(Boolean)
  return {
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    logLines,
  }
}

function assert(condition, message) {
  if (!condition) throw new Error(message)
}

function assertNonZeroExit(res, label) {
  assert(res.status !== null && res.status !== 0, `${label}：期望非零退出，实际 ${res.status}`)
}

function indexOfLine(lines, pattern) {
  return lines.findIndex((line) => pattern.test(line))
}

function assertCredentialsSafe(res) {
  const cliLines = res.logLines.filter((line) => /^(mysql|mysqldump)\|/.test(line))
  for (const line of cliLines) {
    assert(!line.includes('--password'), `凭据不应出现在命令行（--password）：${line}`)
    assert(!line.includes('selftest-secret'), `密码不应出现在命令行：${line}`)
  }
  const cnfLines = res.logLines.filter((line) => line.startsWith('cnf|'))
  assert(cnfLines.length > 0, '应通过 --defaults-extra-file 读取凭据')
  for (const line of cnfLines) {
    const [, mode, path] = line.split('|')
    assert(mode === '600', `临时凭据文件权限应为 600，实际 ${mode}：${line}`)
    assert(!existsSync(path), `临时凭据文件应在脚本退出后删除：${path}`)
  }
  assert(
    !res.logLines.some((line) => line.startsWith('cnf-missing|')),
    '调用时 --defaults-extra-file 必须已存在',
  )
  // 脚本不把密码写进自身输出
  assert(!res.stdout.includes('selftest-secret'), 'stdout 不应泄露密码')
  assert(!res.stderr.includes('selftest-secret'), 'stderr 不应泄露密码')
}

function assertLockReleased(res) {
  const locked = indexOfLine(res.logLines, /^lock-session\|LOCK TABLES/)
  const unlocked = indexOfLine(res.logLines, /^lock-session\|UNLOCK TABLES;/)
  assert(locked >= 0, '应获取维护锁（LOCK TABLES oa_process ...）')
  assert(unlocked > locked, '退出前应发送 UNLOCK TABLES 释放维护锁')
}

let passed = 0
const failures = []

function test(name, fn) {
  const sandbox = createSandbox()
  try {
    fn(sandbox)
    passed += 1
  } catch (error) {
    failures.push(`✗ ${name}：${error.message}`)
  } finally {
    sandbox.cleanup()
  }
}

test('脚本语法与可执行位', () => {
  const syntax = spawnSync('bash', ['-n', realScript], { encoding: 'utf8' })
  assert(syntax.status === 0, `bash -n 失败：${syntax.stderr}`)
  assert((statSync(realScript).mode & 0o111) !== 0, '脚本应保持可执行位')
})

test('dry-run · 无在途审批时只查询不锁写、不备份、不 DROP', (sandbox) => {
  const res = runCutover(sandbox, ['--dry-run'])
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(res.stdout.includes('硬前提通过'), `应输出硬前提通过：\n${res.stdout}`)
  assert(res.stdout.includes('ACT_RU_TASK'), '应列出待 DROP 引擎表')
  assert(res.stdout.includes('dry-run'), '应提示 dry-run 未执行 DROP')
  assert(indexOfLine(res.logLines, /^lock-session/) < 0, 'dry-run 不应获取维护锁')
  assert(indexOfLine(res.logLines, /^drop\|/) < 0, 'dry-run 不应执行 DROP')
  assert(indexOfLine(res.logLines, /^mysqldump\|/) < 0, 'dry-run 不应备份')
  assertCredentialsSafe(res)
})

test('dry-run · 仍有审批中时停止', (sandbox) => {
  const res = runCutover(sandbox, ['--dry-run'], { CUTOVER_INITIAL: '2' })
  assertNonZeroExit(res, 'dry-run 审批中')
  assert(res.stderr.includes('仍有 2 条审批中'), `应输出闸门信息：\n${res.stderr}`)
  assert(indexOfLine(res.logLines, /^drop\|/) < 0, '闸门失败不应 DROP')
})

test('维护锁 · 先加锁再检查，初始在途审批直接停止且释放锁', (sandbox) => {
  const res = runCutover(sandbox, [], { CUTOVER_INITIAL: '1' })
  assertNonZeroExit(res, '初始审批中')
  assert(res.stderr.includes('仍有 1 条审批中'), `应输出闸门信息：\n${res.stderr}`)
  const locked = indexOfLine(res.logLines, /^lock-session\|LOCK TABLES/)
  const checked = indexOfLine(res.logLines, /^lock-session\|.*CUTOVER_IN_PROGRESS/)
  assert(locked >= 0, '应先获取维护锁（LOCK TABLES oa_process ...）')
  assert(checked > locked, '无在途检查必须在持有维护锁的会话内执行')
  assertLockReleased(res)
  assert(indexOfLine(res.logLines, /^mysqldump\|/) < 0, '闸门失败不应备份')
  assert(indexOfLine(res.logLines, /^drop\|/) < 0, '闸门失败不应 DROP')
  assertCredentialsSafe(res)
})

test('静默无引擎表 · 不 DROP、不备份且释放锁', (sandbox) => {
  const res = runCutover(sandbox, [], { CUTOVER_TABLES: '' })
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(res.stdout.includes('没有 ACT_% / FLW_% 引擎表'), `应提示无引擎表：\n${res.stdout}`)
  assertLockReleased(res)
  assert(indexOfLine(res.logLines, /^mysqldump\|/) < 0, '无引擎表不应备份')
  assert(indexOfLine(res.logLines, /^drop\|/) < 0, '无引擎表不应 DROP')
})

test('表名白名单 · 拒绝命令注入表名且不 DROP / 不备份', (sandbox) => {
  const res = runCutover(sandbox, [], {
    CUTOVER_TABLES: 'ACT_OK\nACT_BAD`; DROP TABLE oa_process; --',
  })
  assertNonZeroExit(res, '注入表名')
  assert(
    res.stderr.includes('白名单') || res.stderr.includes('不符合'),
    `应点名表名白名单校验失败：\n${res.stderr}`,
  )
  assertLockReleased(res)
  assert(indexOfLine(res.logLines, /^mysqldump\|/) < 0, '表名校验失败不应备份')
  assert(indexOfLine(res.logLines, /^drop\|/) < 0, '表名校验失败不应执行任何 DROP SQL')
})

test('表名白名单 · 拒绝通配符与小写非引擎表名', (sandbox) => {
  for (const table of ['ACT_%', 'act_ru_task', 'OA_PROCESS']) {
    const res = runCutover(sandbox, ['--dry-run'], { CUTOVER_TABLES: table })
    assertNonZeroExit(res, `非法表名 ${table}`)
    assert(res.stderr.includes('不符合'), `非法表名 ${table} 应被白名单拒绝：\n${res.stderr}`)
    assert(indexOfLine(res.logLines, /^drop\|/) < 0, `非法表名 ${table} 不应 DROP`)
  }
})

test('主流程 · 持锁完成检查→二次确认→DROP，不备份时也二次确认', (sandbox) => {
  const res = runCutover(sandbox, [])
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const locked = indexOfLine(res.logLines, /^lock-session\|LOCK TABLES/)
  const initial = indexOfLine(res.logLines, /^lock-session\|.*CUTOVER_IN_PROGRESS/)
  const tables = indexOfLine(res.logLines, /^mysql\|.*information_schema\.TABLES/)
  const recheck = indexOfLine(res.logLines, /^lock-session\|.*CUTOVER_RECHECK/)
  const drop = indexOfLine(res.logLines, /^drop\|/)
  assert(locked >= 0 && initial > locked, '应持锁做初始闸门检查')
  assert(tables > initial, '应在初始闸门后列出引擎表')
  assert(recheck > tables, 'DROP 前应做二次确认')
  assert(drop > recheck, '二次确认通过后才 DROP')
  assertLockReleased(res)
  assert(
    res.logLines.some(
      (line) =>
        line.startsWith('drop|') &&
        line.includes('DROP TABLE IF EXISTS `ACT_RU_TASK`;') &&
        line.includes('DROP TABLE IF EXISTS `FLW_RU_BATCH`;'),
    ),
    `DROP SQL 应使用白名单表名：\n${res.logLines.join('\n')}`,
  )
  assert(indexOfLine(res.logLines, /^mysqldump\|/) < 0, '未指定 --backup-dir 不应备份')
  assertCredentialsSafe(res)
})

test('备份 · 使用 --single-transaction 并校验完整性后 DROP', (sandbox) => {
  const res = runCutover(sandbox, ['--backup-dir', sandbox.backupDir])
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const dumpLine = res.logLines.find((line) => line.startsWith('mysqldump|'))
  assert(dumpLine, '应调用 mysqldump')
  assert(
    dumpLine.includes('--single-transaction'),
    `mysqldump 缺少 --single-transaction：${dumpLine}`,
  )
  assert(
    dumpLine.includes('--skip-lock-tables'),
    `mysqldump 应保留 --skip-lock-tables：${dumpLine}`,
  )
  assert(dumpLine.includes('ACT_RU_TASK'), 'mysqldump 应收到引擎表参数')
  assert(dumpLine.includes('FLW_RU_BATCH'), 'mysqldump 应收到引擎表参数')
  assert(dumpLine.includes('lingshu_oa'), 'mysqldump 应包含数据库名')
  const files = readdirSync(sandbox.backupDir)
  assert(
    files.length === 1 && files[0].endsWith('.sql'),
    `备份目录应只有最终 .sql 文件（无 .part 残留），实际：${files.join(', ')}`,
  )
  const content = readFileSync(join(sandbox.backupDir, files[0]), 'utf8')
  assert(content.includes('-- Dump completed'), '备份文件应包含 Dump completed 标记')
  assert(res.stdout.includes('备份完成并校验通过'), `应输出备份校验通过：\n${res.stdout}`)
  const recheck = indexOfLine(res.logLines, /^lock-session\|.*CUTOVER_RECHECK/)
  const dump = indexOfLine(res.logLines, /^mysqldump\|/)
  const drop = indexOfLine(res.logLines, /^drop\|/)
  assert(recheck > dump, '二次确认应在备份之后')
  assert(drop > recheck, '二次确认应在 DROP 之前')
  assertLockReleased(res)
  assertCredentialsSafe(res)
})

test('备份 · mysqldump 失败时不 DROP、清理 .part 且释放锁', (sandbox) => {
  const res = runCutover(sandbox, ['--backup-dir', sandbox.backupDir], {
    CUTOVER_DUMP_MODE: 'fail',
  })
  assertNonZeroExit(res, 'mysqldump 失败')
  assert(res.stderr.includes('mysqldump 失败'), `应提示 mysqldump 失败：\n${res.stderr}`)
  assert(existsSync(sandbox.backupDir), '备份目录应已创建')
  assert(
    readdirSync(sandbox.backupDir).length === 0,
    `失败后应清理 partial 备份，实际：${readdirSync(sandbox.backupDir).join(', ')}`,
  )
  assert(indexOfLine(res.logLines, /^drop\|/) < 0, '备份失败不应 DROP')
  assertLockReleased(res)
})

for (const [mode, message] of [
  ['empty', '备份文件为空'],
  ['nofooter', 'Dump completed'],
]) {
  test(`备份 · 完整性校验失败（${mode}）时不 DROP 且清理残留`, (sandbox) => {
    const res = runCutover(sandbox, ['--backup-dir', sandbox.backupDir], {
      CUTOVER_DUMP_MODE: mode,
    })
    assertNonZeroExit(res, `备份完整性失败 ${mode}`)
    assert(res.stderr.includes(message), `应提示完整性失败（${message}）：\n${res.stderr}`)
    assert(
      readdirSync(sandbox.backupDir).length === 0,
      `校验失败后不应留下备份文件，实际：${readdirSync(sandbox.backupDir).join(', ')}`,
    )
    assert(indexOfLine(res.logLines, /^drop\|/) < 0, '备份校验失败不应 DROP')
    assertLockReleased(res)
  })
}

test('二次确认 · 备份后发现新审批中时停止且不 DROP', (sandbox) => {
  const res = runCutover(sandbox, ['--backup-dir', sandbox.backupDir], {
    CUTOVER_INITIAL: '0',
    CUTOVER_RECHECK: '1',
  })
  assertNonZeroExit(res, '二次确认发现审批中')
  assert(res.stderr.includes('二次确认'), `应提示二次确认失败：\n${res.stderr}`)
  assert(indexOfLine(res.logLines, /^drop\|/) < 0, '二次确认失败不应 DROP')
  const files = readdirSync(sandbox.backupDir)
  assert(
    files.length === 1 && files[0].endsWith('.sql'),
    '已通过校验的备份应保留，实际：' + files.join(', '),
  )
  assertLockReleased(res)
})

test('参数校验 · --backup-dir 缺少值时失败且不访问数据库', (sandbox) => {
  const res = runCutover(sandbox, ['--backup-dir'])
  assertNonZeroExit(res, '缺少 --backup-dir 值')
  assert(res.stderr.includes('--backup-dir'), `应提示缺少参数值：\n${res.stderr}`)
  assert(res.logLines.length === 0, '参数错误不应调用 mysql/mysqldump')
})

test('脚本源码 · 不得再用命令行 --password 传凭据', () => {
  assert(!realScriptText.includes('--password'), '脚本源码不应包含 --password 命令行参数')
})

if (failures.length) {
  console.error('flowable8-cutover 离线自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`flowable8-cutover self-test ok (${passed} cases)`)
