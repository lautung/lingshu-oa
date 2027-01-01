#!/usr/bin/env node
// perf/ops 脚本离线行为自测（#537）：
// 在临时沙箱里复制真实的 perf/ops/*.sh，用 stub docker/curl 替代真实 Docker 与压测栈，验证：
// - restore 先校验快照（存在/非空/gzip/tar/dump 完成标记）与 compose 配置，失败绝不 down -v、
//   不删卷；凭据不出现在命令行；参数注入被拒绝；SKIP_BUILD=1 透传为 --no-build
// - snapshot 原子发布（先写临时目录再 rename），中途失败保留旧快照且不残留半成品
// - round 校验轮次名/脚本/采样秒数；附件档备份并恢复用户 compose.override.yaml（含失败路径）；
//   SKIP_BUILD 透传给 restore.sh 与 compose up
// - row-counts 凭据走容器环境、不接受参数、失败非零退出
import { spawnSync } from 'node:child_process'
import {
  chmodSync,
  copyFileSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { gzipSync } from 'node:zlib'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const realOpsDir = join(repoRoot, 'perf/ops')
const opsScripts = [
  'restore.sh',
  'snapshot.sh',
  'round.sh',
  'row-counts.sh',
  'observe.sh',
  'collect.sh',
]

function writeExecutable(filePath, content) {
  mkdirSync(dirname(filePath), { recursive: true })
  writeFileSync(filePath, content, 'utf8')
  chmodSync(filePath, 0o755)
}

function writeFile(filePath, content) {
  mkdirSync(dirname(filePath), { recursive: true })
  writeFileSync(filePath, content, 'utf8')
}

function createSandbox() {
  const root = mkdtempSync(join(tmpdir(), 'perf-ops-selftest-'))
  const binDir = join(root, 'bin')
  const tmpDir = join(root, 'tmp')
  const emptyDir = join(root, 'empty')
  const logsDir = join(root, 'logs')
  mkdirSync(binDir, { recursive: true })
  mkdirSync(tmpDir, { recursive: true })
  mkdirSync(emptyDir, { recursive: true })
  mkdirSync(logsDir, { recursive: true })
  mkdirSync(join(root, 'perf/ops'), { recursive: true })
  for (const name of opsScripts) {
    copyFileSync(join(realOpsDir, name), join(root, 'perf/ops', name))
    chmodSync(join(root, 'perf/ops', name), 0o755)
  }
  copyFileSync(join(repoRoot, 'perf/mixed.js'), join(root, 'perf/mixed.js'))

  const dockerLog = join(logsDir, 'docker.log')
  writeFile(dockerLog, '')

  // stub docker：记录每次调用；按需模拟 dump、tar、stats、postgres ping/query 与强制失败。
  writeExecutable(
    join(binDir, 'docker'),
    `#!/usr/bin/env bash
set -u
log="\${PERF_SELFTEST_DOCKER_LOG:?}"
printf '%s\\n' "$*" >> "$log"
if [ -n "\${PERF_SELFTEST_FAIL_ON:-}" ]; then
  case " $* " in
    *"\${PERF_SELFTEST_FAIL_ON}"*) printf 'forced docker failure: %s\\n' "\${PERF_SELFTEST_FAIL_ON}" >&2; exit 9 ;;
  esac
fi
if [ -n "\${PERF_SELFTEST_FAIL_ON_RESTART:-}" ]; then
  case " $* " in
    *" --wait-timeout "*) printf 'forced docker restart failure\\n' >&2; exit 9 ;;
  esac
fi
if [ "\${1:-}" = compose ] && [ "\${2:-}" = up ]; then
  if [ -f compose.override.yaml ]; then
    printf 'OVERRIDE_BEGIN\\n' >> "$log"
    cat compose.override.yaml >> "$log"
    printf 'OVERRIDE_END\\n' >> "$log"
  else
    printf 'OVERRIDE_MISSING\\n' >> "$log"
  fi
fi
if [ "\${1:-}" = info ]; then exit 0; fi
case " $* " in
  *" compose version "*|*" compose config "*|*" image inspect "*) exit 0 ;;
  *" compose down "*|*" compose stop "*|*" compose start "*|*" compose build "*) exit 0 ;;
  *" compose up "*) exit 0 ;;
  *" volume create "*) exit 0 ;;
  *" pg_dump "*) printf -- '-- PostgreSQL database dump\\nCREATE TABLE t (id int);\\n-- PostgreSQL database dump complete\\n'; exit 0 ;;
esac
if [ "\${1:-}" = stats ]; then
  printf 'lingshu-oa-postgres-1,1.0%%,10MiB / 1GiB,0B / 0B,0B / 0B\\n'
  exit 0
fi
if [ "\${1:-}" = run ]; then
  out_host=""
  prev=""
  for arg in "$@"; do
    if [ "\${prev}" = "-v" ]; then
      case "\${arg}" in
        *:/out) out_host="\${arg%:/out}" ;;
      esac
    fi
    prev="$arg"
  done
  case " $* " in
    *" tar czf /out/"*)
      name=""
      for arg in "$@"; do
        case "\${arg}" in
          /out/*.tgz) name="\${arg#/out/}" ;;
        esac
      done
      if [ -z "\${out_host}" ] || [ -z "\${name}" ]; then
        printf 'stub: missing tar out mapping\\n' >&2
        exit 1
      fi
      mkdir -p "\${out_host}"
      tar -czf "\${out_host}/\${name}" -C "\${PERF_SELFTEST_EMPTY_DIR}" .
      exit 0
      ;;
    *" grafana/k6"*)
      cat > /dev/null
      exit 0
      ;;
    *" tar xzf "*)
      exit 0
      ;;
  esac
fi
case " $* " in
  *" compose exec -T postgres "*)
    case " $* " in
      *" pg_isready "*) exit 0 ;;
      *" pg_dump "*) printf -- '-- PostgreSQL database dump\\nCREATE TABLE t (id int);\\n-- PostgreSQL database dump complete\\n'; exit 0 ;;
      *"COUNT(*)"*)
        printf 'oa_process|42\noa_process_record|7\n'
        exit 0
        ;;
    esac
    cat > /dev/null
    exit 0
    ;;
esac
exit 0
`,
  )
  writeExecutable(
    join(binDir, 'curl'),
    `#!/usr/bin/env bash
printf '{"status":"UP"}\\n'
`,
  )

  return {
    root,
    binDir,
    tmpDir,
    emptyDir,
    dockerLog,
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

const ISOLATED_ENV_KEYS = [
  'SKIP_BUILD',
  'OBS_SECONDS',
  'COMPOSE_WAIT_TIMEOUT',
  'POSTGRES_PASSWORD',
  'PERF_SELFTEST_FAIL_ON',
  'PERF_SELFTEST_FAIL_ON_RESTART',
  'PERF_SELFTEST_DOCKER_LOG',
  'PERF_SELFTEST_EMPTY_DIR',
]

function cleanEnv(sandbox, extraEnv = {}) {
  const env = { ...process.env }
  for (const key of ISOLATED_ENV_KEYS) delete env[key]
  return {
    ...env,
    PATH: `${sandbox.binDir}:${process.env.PATH}`,
    TMPDIR: sandbox.tmpDir,
    PERF_SELFTEST_DOCKER_LOG: sandbox.dockerLog,
    PERF_SELFTEST_EMPTY_DIR: sandbox.emptyDir,
    ...extraEnv,
  }
}

function runScript(sandbox, script, args = [], extraEnv = {}) {
  writeFile(sandbox.dockerLog, '')
  const result = spawnSync('bash', [join(sandbox.root, script), ...args], {
    cwd: sandbox.root,
    env: cleanEnv(sandbox, extraEnv),
    encoding: 'utf8',
    timeout: 20000,
  })
  return {
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    dockerLog: readFileSync(sandbox.dockerLog, 'utf8'),
  }
}

// 解析 stub 记录的 compose up 调用及其执行时的 override 文件快照（紧跟命令行的 OVERRIDE_* 块）。
function composeUpEntries(dockerLog) {
  const lines = dockerLog.split('\n')
  const entries = []
  for (let index = 0; index < lines.length; index += 1) {
    if (!lines[index].startsWith('compose up ')) continue
    const entry = { command: lines[index], override: null, overrideMissing: false }
    if (lines[index + 1] === 'OVERRIDE_BEGIN') {
      const end = lines.indexOf('OVERRIDE_END', index + 2)
      if (end >= 0) {
        entry.override = lines.slice(index + 2, end).join('\n')
        index = end
      }
    } else if (lines[index + 1] === 'OVERRIDE_MISSING') {
      entry.overrideMissing = true
      index += 1
    }
    entries.push(entry)
  }
  return entries
}

function makeTarGz(filePath, emptyDir) {
  mkdirSync(dirname(filePath), { recursive: true })
  const result = spawnSync('tar', ['-czf', filePath, '-C', emptyDir, '.'])
  if (result.status !== 0) throw new Error(`tar 创建失败：${result.stderr}`)
}

function writeValidSnapshot(sandbox) {
  const snap = join(sandbox.root, 'perf/snapshot')
  mkdirSync(snap, { recursive: true })
  writeFileSync(
    join(snap, 'postgres.sql.gz'),
    gzipSync(
      '-- PostgreSQL database dump\nCREATE TABLE t (id int);\n-- PostgreSQL database dump complete\n',
    ),
  )
  makeTarGz(join(snap, 'process-definitions.tgz'), sandbox.emptyDir)
  makeTarGz(join(snap, 'minio-data.tgz'), sandbox.emptyDir)
  return snap
}

function snapshotEntries(sandbox) {
  const perfDir = join(sandbox.root, 'perf')
  return existsSync(perfDir) ? readdirSync(perfDir) : []
}

function assertNoCredentials(dockerLog, label) {
  for (const forbidden of [
    '-proot',
    '--password',
    '-p=root',
    'PGPASSWORD=lingshu',
    'POSTGRES_PASSWORD=lingshu',
  ]) {
    if (dockerLog.includes(forbidden)) {
      throw new Error(`${label} 命令行泄露凭据（${forbidden}）：\n${dockerLog}`)
    }
  }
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

function assert(condition, message) {
  if (!condition) throw new Error(message)
}

function assertRejected(res, label) {
  assert(res.status !== null && res.status !== 0, `${label} 期望非零退出，实际 ${res.status}`)
  assert(
    !res.dockerLog.includes('compose down'),
    `${label} 失败时不应执行 compose down：\n${res.dockerLog}`,
  )
  assert(!res.dockerLog.includes('--volumes'), `${label} 失败时不应触碰数据卷：\n${res.dockerLog}`)
}

// ---------------------------------------------------------------------------
// restore.sh
// ---------------------------------------------------------------------------

const invalidSnapshotCases = [
  {
    label: '快照目录缺失',
    mutate: (sandbox) =>
      rmSync(join(sandbox.root, 'perf/snapshot'), { recursive: true, force: true }),
  },
  {
    label: '缺少 minio-data.tgz',
    mutate: (sandbox) => rmSync(join(sandbox.root, 'perf/snapshot/minio-data.tgz')),
  },
  {
    label: '空 dump 文件',
    mutate: (sandbox) => writeFile(join(sandbox.root, 'perf/snapshot/postgres.sql.gz'), ''),
  },
  {
    label: 'dump 不是 gzip',
    mutate: (sandbox) =>
      writeFile(join(sandbox.root, 'perf/snapshot/postgres.sql.gz'), 'not gzip\n'),
  },
  {
    label: 'dump 缺少完成标记（截断）',
    mutate: (sandbox) =>
      writeFileSync(
        join(sandbox.root, 'perf/snapshot/postgres.sql.gz'),
        gzipSync('-- PostgreSQL database dump\nCREATE TABLE t (id int);\n'),
      ),
  },
  {
    label: '卷 tar 损坏',
    mutate: (sandbox) =>
      writeFile(join(sandbox.root, 'perf/snapshot/process-definitions.tgz'), 'broken\n'),
  },
]

for (const { label, mutate } of invalidSnapshotCases) {
  test(`restore · ${label}时拒绝删除数据卷`, (sandbox) => {
    writeValidSnapshot(sandbox)
    mutate(sandbox)
    const res = runScript(sandbox, 'perf/ops/restore.sh', ['slow-test.log'])
    assertRejected(res, label)
  })
}

test('restore · compose 配置无效时在 down -v 前失败', (sandbox) => {
  writeValidSnapshot(sandbox)
  const res = runScript(sandbox, 'perf/ops/restore.sh', ['slow-test.log'], {
    PERF_SELFTEST_FAIL_ON: 'compose config',
  })
  assert(res.status !== null && res.status !== 0, `期望非零退出，实际 ${res.status}`)
  assert(
    !res.dockerLog.includes('compose down'),
    `compose config 失败不应 down：\n${res.dockerLog}`,
  )
  assert(res.dockerLog.includes('compose config'), `应先校验 compose 配置：\n${res.dockerLog}`)
})

test('restore · 拒绝慢日志文件名注入与路径穿越', (sandbox) => {
  writeValidSnapshot(sandbox)
  for (const bad of [
    '../evil.log',
    'slow/evil.log',
    '-slow.log',
    'slow.log;DROP TABLE x',
    'slow log.log',
    '/tmp/evil.log',
  ]) {
    const res = runScript(sandbox, 'perf/ops/restore.sh', [bad])
    assert(res.status !== null && res.status !== 0, `非法参数 ${JSON.stringify(bad)} 应被拒绝`)
    assert(
      res.dockerLog === '',
      `非法参数 ${JSON.stringify(bad)} 不应调用 docker：\n${res.dockerLog}`,
    )
  }
})

test('restore · 先 down -v 再恢复卷、导入 dump、起栈与慢 SQL', (sandbox) => {
  writeValidSnapshot(sandbox)
  const res = runScript(sandbox, 'perf/ops/restore.sh', ['slow-baseline-1.log'])
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const log = res.dockerLog
  const downAt = log.indexOf('compose down --volumes --remove-orphans')
  const volumeAt = log.indexOf('volume create lingshu-oa_process-definitions')
  const upAt = log.indexOf('compose up -d postgres')
  assert(downAt >= 0, `应执行 down --volumes：\n${log}`)
  assert(volumeAt > downAt, `应先 down 再重建卷：\n${log}`)
  assert(log.includes('pg_isready -h 127.0.0.1 '), '恢复必须等待正式 TCP 实例')
  assert(upAt > volumeAt, `应在恢复卷后启动 postgres：\n${log}`)
  assert(log.includes('exec psql'), `dump 导入应走容器内 psql：\n${log}`)
  assert(
    log.includes('chown -R 1001:0 /dst'),
    `恢复 minio-data 卷后应把属主改成非 root 1001:0（#535）：\n${log}`,
  )
  assert(
    log.includes('ALTER SYSTEM SET logging_collector = on') &&
      log.includes('ALTER SYSTEM SET log_min_duration_statement = 100') &&
      log.includes('ALTER SYSTEM SET log_filename = '),
    `应配置 PostgreSQL 慢 SQL 文件日志：\n${log}`,
  )
  assert(
    log.includes('compose restart postgres'),
    `logging_collector 生效应重启 postgres：\n${log}`,
  )
  assert(log.includes('slow-baseline-1.log'), `慢日志文件名应传入 SQL：\n${log}`)
  assert(log.includes('compose up -d --wait'), `应 --wait 启动全栈：\n${log}`)
  assert(!log.includes('--no-build'), `未设置 SKIP_BUILD 不应带 --no-build：\n${log}`)
  assertNoCredentials(log, 'restore')
})

test('restore · SKIP_BUILD=1 时 compose up 带 --no-build', (sandbox) => {
  writeValidSnapshot(sandbox)
  const res = runScript(sandbox, 'perf/ops/restore.sh', ['slow-skip.log'], { SKIP_BUILD: '1' })
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(
    res.dockerLog.includes('compose up -d --no-build postgres'),
    `恢复 postgres 应带 --no-build：\n${res.dockerLog}`,
  )
  assert(
    res.dockerLog.includes('compose up -d --no-build --wait'),
    `起全栈应带 --no-build：\n${res.dockerLog}`,
  )
})

test('restore · SKIP_BUILD 非 0/1 时拒绝执行', (sandbox) => {
  writeValidSnapshot(sandbox)
  const res = runScript(sandbox, 'perf/ops/restore.sh', ['slow-bad.log'], { SKIP_BUILD: 'yes' })
  assertRejected(res, 'SKIP_BUILD=yes')
})

// ---------------------------------------------------------------------------
// snapshot.sh
// ---------------------------------------------------------------------------

test('snapshot · 原子发布完整快照并替换旧目录', (sandbox) => {
  const snap = join(sandbox.root, 'perf/snapshot')
  mkdirSync(snap, { recursive: true })
  writeFile(join(snap, 'old-marker.txt'), 'old')

  const res = runScript(sandbox, 'perf/ops/snapshot.sh')
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const files = readdirSync(snap).sort()
  assert(
    files.join(',') === 'minio-data.tgz,postgres.sql.gz,process-definitions.tgz',
    `快照目录应只含三个产物，实际：${files.join(',')}`,
  )
  for (const file of files) {
    assert(readFileSync(join(snap, file)).length > 0, `${file} 不应为空`)
  }
  assert(
    !snapshotEntries(sandbox).some((name) => name.startsWith('.snapshot')),
    `不应残留临时/旧快照目录：${snapshotEntries(sandbox).join(',')}`,
  )
  assert(res.dockerLog.includes('pg_dump'), `应调用 pg_dump：\n${res.dockerLog}`)
  assert(
    res.dockerLog.includes('tar czf /out/process-definitions.tgz'),
    '应打包 process-definitions 卷',
  )
  assert(res.dockerLog.includes('tar czf /out/minio-data.tgz'), '应打包 minio-data 卷')
  assertNoCredentials(res.dockerLog, 'snapshot')
})

test('snapshot · 中途失败保留旧快照且不残留半成品', (sandbox) => {
  const snap = join(sandbox.root, 'perf/snapshot')
  mkdirSync(snap, { recursive: true })
  writeFile(join(snap, 'old-marker.txt'), 'old')

  const res = runScript(sandbox, 'perf/ops/snapshot.sh', [], {
    PERF_SELFTEST_FAIL_ON: 'minio-data.tgz',
  })
  assert(res.status !== null && res.status !== 0, `失败应非零退出，实际 ${res.status}`)
  assert(readdirSync(snap).join(',') === 'old-marker.txt', '旧快照应保持不变')
  assert(readFileSync(join(snap, 'old-marker.txt'), 'utf8') === 'old', '旧快照内容被破坏')
  assert(
    !snapshotEntries(sandbox).some((name) => name.startsWith('.snapshot')),
    `失败后不应残留临时目录：${snapshotEntries(sandbox).join(',')}`,
  )
})

// ---------------------------------------------------------------------------
// row-counts.sh
// ---------------------------------------------------------------------------

test('row-counts · 凭据走容器环境并输出行数', (sandbox) => {
  const res = runScript(sandbox, 'perf/ops/row-counts.sh')
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(res.stdout.includes('oa_process|42'), `应输出查询结果：${res.stdout}`)
  assert(
    res.dockerLog.includes('exec -T postgres') && res.dockerLog.includes('COUNT(*)'),
    `应通过 postgres 容器执行行数查询：\n${res.dockerLog}`,
  )
  assertNoCredentials(res.dockerLog, 'row-counts')
})

test('row-counts · 拒绝额外参数且 docker 失败非零退出', (sandbox) => {
  const withArg = runScript(sandbox, 'perf/ops/row-counts.sh', ['extra'])
  assert(withArg.status !== null && withArg.status !== 0, '额外参数应被拒绝')
  assert(withArg.dockerLog === '', '参数非法时不应调用 docker')

  const failed = runScript(sandbox, 'perf/ops/row-counts.sh', [], {
    PERF_SELFTEST_FAIL_ON: 'compose exec',
  })
  assert(failed.status !== null && failed.status !== 0, 'docker 失败应非零退出')
})

// ---------------------------------------------------------------------------
// round.sh
// ---------------------------------------------------------------------------

test('collect · 校验 label 并拒绝额外参数', (sandbox) => {
  const valid = runScript(sandbox, 'perf/ops/collect.sh', ['baseline-1'])
  assert(valid.status === 0, `合法 label 应成功，实际 ${valid.status}\n${valid.stderr}`)
  for (const bad of ['../evil', 'a/b', '-x', 'a;b']) {
    const res = runScript(sandbox, 'perf/ops/collect.sh', [bad])
    assert(res.status !== null && res.status !== 0, `非法 label ${JSON.stringify(bad)} 应被拒绝`)
    assert(res.dockerLog === '', `非法 label 不应调用 docker：\n${res.dockerLog}`)
  }
  const extra = runScript(sandbox, 'perf/ops/collect.sh', ['baseline-1', 'extra'])
  assert(extra.status !== null && extra.status !== 0, '额外参数应被拒绝')
})

test('round · 拒绝非法轮次名、档位与缺失脚本且不触碰 docker/override', (sandbox) => {
  writeValidSnapshot(sandbox)
  const override = join(sandbox.root, 'compose.override.yaml')
  writeFile(override, 'user-override\n')
  const badNames = ['../evil', 'a/b', 'a b', '-name', 'a;rm -rf /', 'a..b']
  for (const name of badNames) {
    const res = runScript(sandbox, 'perf/ops/round.sh', [name, 'baseline'], { OBS_SECONDS: '0' })
    assert(res.status !== null && res.status !== 0, `非法轮次名 ${JSON.stringify(name)} 应被拒绝`)
    assert(
      res.dockerLog === '',
      `非法轮次名 ${JSON.stringify(name)} 不应调用 docker：\n${res.dockerLog}`,
    )
  }
  const badTier = runScript(sandbox, 'perf/ops/round.sh', ['ok-name', 'turbo'], {
    OBS_SECONDS: '0',
  })
  assert(badTier.status !== null && badTier.status !== 0, '未知 TIER 应被拒绝')
  assert(badTier.dockerLog === '', '未知 TIER 不应调用 docker')

  const badScript = runScript(
    sandbox,
    'perf/ops/round.sh',
    ['ok-name', 'baseline', 'perf/nope.js'],
    {
      OBS_SECONDS: '0',
    },
  )
  assert(badScript.status !== null && badScript.status !== 0, '缺失脚本应被拒绝')
  assert(badScript.dockerLog === '', '缺失脚本不应调用 docker')

  const badObs = runScript(sandbox, 'perf/ops/round.sh', ['ok-name', 'baseline'], {
    OBS_SECONDS: 'abc',
  })
  assert(badObs.status !== null && badObs.status !== 0, '非法 OBS_SECONDS 应被拒绝')
  for (const badTimeout of ['0', 'abc']) {
    const res = runScript(sandbox, 'perf/ops/round.sh', ['ok-name', 'baseline'], {
      OBS_SECONDS: '0',
      COMPOSE_WAIT_TIMEOUT: badTimeout,
    })
    assert(
      res.status !== null && res.status !== 0,
      `非法 COMPOSE_WAIT_TIMEOUT ${badTimeout} 应被拒绝`,
    )
    assert(res.dockerLog === '', '非法 COMPOSE_WAIT_TIMEOUT 不应调用 docker')
  }
  assert(readFileSync(override, 'utf8') === 'user-override\n', '失败不应改动用户 override')
})

test('round · 附件档备份并恢复用户 compose.override.yaml', (sandbox) => {
  writeValidSnapshot(sandbox)
  const override = join(sandbox.root, 'compose.override.yaml')
  const sentinel = 'services:\n  postgres:\n    ports: []\n# USER-OVERRIDE\n'
  writeFile(override, sentinel)
  writeFile(join(sandbox.root, 'perf/attachment.js'), '// attachment stub\n')

  const res = runScript(
    sandbox,
    'perf/ops/round.sh',
    ['attachment-1', 'baseline', 'perf/attachment.js'],
    {
      OBS_SECONDS: '0',
    },
  )
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(readFileSync(override, 'utf8') === sentinel, '用户 override 内容应原样恢复')
  assert(
    res.dockerLog.includes('S3_PUBLIC_ENDPOINT: http://host.docker.internal:9000'),
    `附件档运行期应注入 S3_PUBLIC_ENDPOINT：\n${res.dockerLog}`,
  )
  const recovery = composeUpEntries(res.dockerLog).filter((entry) =>
    entry.command.includes('--wait-timeout'),
  )
  assert(recovery.length === 1, `恢复后应重启一次受影响服务：\n${res.dockerLog}`)
  assert(
    recovery[0].command === 'compose up -d --wait --wait-timeout 300',
    `恢复重启应带 --wait 与超时：${recovery[0].command}`,
  )
  assert(
    recovery[0].override?.includes('# USER-OVERRIDE'),
    `恢复重启必须使用归还后的用户 override：\n${JSON.stringify(recovery[0])}`,
  )
  assert(readdirSync(sandbox.tmpDir).length === 0, 'override 备份临时文件应清理')
})

test('round · 附件档运行失败也恢复用户 override，无原 override 时不留文件', (sandbox) => {
  writeValidSnapshot(sandbox)
  const override = join(sandbox.root, 'compose.override.yaml')
  const sentinel = 'services:\n  postgres:\n    ports: []\n# USER-OVERRIDE\n'
  writeFile(override, sentinel)
  writeFile(join(sandbox.root, 'perf/attachment.js'), '// attachment stub\n')

  const failedWithOriginal = runScript(
    sandbox,
    'perf/ops/round.sh',
    ['attachment-fail', 'baseline', 'perf/attachment.js'],
    { OBS_SECONDS: '0', PERF_SELFTEST_FAIL_ON: 'grafana/k6' },
  )
  assert(failedWithOriginal.status !== null && failedWithOriginal.status !== 0, 'k6 失败应非零退出')
  assert(readFileSync(override, 'utf8') === sentinel, '失败路径也应恢复用户 override')
  const failedRecovery = composeUpEntries(failedWithOriginal.dockerLog).filter((entry) =>
    entry.command.includes('--wait-timeout'),
  )
  assert(
    failedRecovery.length === 1 &&
      failedRecovery[0].command === 'compose up -d --wait --wait-timeout 300',
    `异常路径恢复 override 后应重启服务：\n${failedWithOriginal.dockerLog}`,
  )
  assert(
    failedRecovery[0].override?.includes('# USER-OVERRIDE'),
    `异常恢复重启必须使用用户 override：\n${JSON.stringify(failedRecovery[0])}`,
  )
  assert(readdirSync(sandbox.tmpDir).length === 0, '失败后不应残留 override 备份')

  rmSync(override)
  const failedWithoutOriginal = runScript(
    sandbox,
    'perf/ops/round.sh',
    ['attachment-fail2', 'baseline', 'perf/attachment.js'],
    { OBS_SECONDS: '0', PERF_SELFTEST_FAIL_ON: 'grafana/k6' },
  )
  assert(
    failedWithoutOriginal.status !== null && failedWithoutOriginal.status !== 0,
    'k6 失败应非零退出',
  )
  assert(!existsSync(override), '原本没有 override 时失败后不应留下注入文件')
  const missingRecovery = composeUpEntries(failedWithoutOriginal.dockerLog).filter((entry) =>
    entry.command.includes('--wait-timeout'),
  )
  assert(
    missingRecovery.length === 1 && missingRecovery[0].overrideMissing,
    `原本没有 override 时恢复重启应在无 override 下执行：\n${failedWithoutOriginal.dockerLog}`,
  )
  assert(readdirSync(sandbox.tmpDir).length === 0, '失败后不应残留 override 备份')
})

test('round · 恢复 override 后重启失败给出提示并非零退出', (sandbox) => {
  writeValidSnapshot(sandbox)
  const override = join(sandbox.root, 'compose.override.yaml')
  const sentinel = 'services:\n  postgres:\n    ports: []\n# USER-OVERRIDE\n'
  writeFile(override, sentinel)
  writeFile(join(sandbox.root, 'perf/attachment.js'), '// attachment stub\n')

  const res = runScript(
    sandbox,
    'perf/ops/round.sh',
    ['attachment-restart-fail', 'baseline', 'perf/attachment.js'],
    { OBS_SECONDS: '0', PERF_SELFTEST_FAIL_ON: '--wait-timeout' },
  )
  assert(res.status !== null && res.status !== 0, '恢复重启失败应非零退出')
  assert(
    res.stderr.includes('恢复 compose.override.yaml 后重启服务失败'),
    `应给出重启失败提示：\n${res.stderr}`,
  )
  assert(readFileSync(override, 'utf8') === sentinel, '重启失败也应已归还用户 override')
  assert(readdirSync(sandbox.tmpDir).length === 0, '重启失败后不应残留 override 备份')
})

test('round · 异常退出时恢复重启失败保留失败提示且 override 已归还', (sandbox) => {
  writeValidSnapshot(sandbox)
  const override = join(sandbox.root, 'compose.override.yaml')
  const sentinel = 'services:\n  postgres:\n    ports: []\n# USER-OVERRIDE\n'
  writeFile(override, sentinel)
  writeFile(join(sandbox.root, 'perf/attachment.js'), '// attachment stub\n')

  const res = runScript(
    sandbox,
    'perf/ops/round.sh',
    ['attachment-exception-restart', 'baseline', 'perf/attachment.js'],
    {
      OBS_SECONDS: '0',
      PERF_SELFTEST_FAIL_ON: 'grafana/k6',
      PERF_SELFTEST_FAIL_ON_RESTART: '1',
    },
  )
  assert(res.status !== null && res.status !== 0, 'k6 + 恢复重启失败应非零退出')
  assert(
    res.stderr.includes('恢复 compose.override.yaml 后重启服务失败'),
    `异常路径重启失败也应给出提示：\n${res.stderr}`,
  )
  assert(readFileSync(override, 'utf8') === sentinel, '异常路径也应归还用户 override')
  assert(readdirSync(sandbox.tmpDir).length === 0, '异常路径不应残留 override 备份')
})

test('round · 非附件档不改动用户 override', (sandbox) => {
  writeValidSnapshot(sandbox)
  const override = join(sandbox.root, 'compose.override.yaml')
  const sentinel = 'services:\n  postgres:\n    ports: []\n'
  writeFile(override, sentinel)
  const res = runScript(sandbox, 'perf/ops/round.sh', ['smoke-1', 'smoke'], { OBS_SECONDS: '0' })
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(readFileSync(override, 'utf8') === sentinel, '非附件档不应改写用户 override')
  assert(!res.dockerLog.includes('S3_PUBLIC_ENDPOINT'), '非附件档不应注入 S3 override')
})

test('round · SKIP_BUILD=1 透传到 restore.sh 与附件档 compose up', (sandbox) => {
  writeValidSnapshot(sandbox)
  writeFile(join(sandbox.root, 'perf/attachment.js'), '// attachment stub\n')
  const res = runScript(
    sandbox,
    'perf/ops/round.sh',
    ['attachment-skip', 'baseline', 'perf/attachment.js'],
    { OBS_SECONDS: '0', SKIP_BUILD: '1' },
  )
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(
    res.dockerLog.includes('compose up -d --no-build postgres'),
    `restore.sh 应继承 SKIP_BUILD=1：\n${res.dockerLog}`,
  )
  assert(
    res.dockerLog.includes('compose up -d --no-build --wait lingshu-oa-server'),
    `附件档 compose up 也应带 --no-build：\n${res.dockerLog}`,
  )
  assert(
    res.dockerLog.includes('compose up -d --no-build --wait --wait-timeout 300'),
    `附件档恢复 restart 也应带 --no-build：\n${res.dockerLog}`,
  )
})

if (failures.length) {
  console.error('perf/ops 离线自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`perf/ops self-test ok (${passed} cases)`)
