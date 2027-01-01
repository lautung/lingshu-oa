#!/usr/bin/env node
// scripts/test-round.sh 的离线行为自测（#304）：
// 在临时沙箱仓库里复制真实的 scripts/test-round.sh，用 stub 工具替代 Docker/npm/k6/ZAP，
// 验证前置快速失败、zap.sh 可执行校验、SKIP_BUILD/stack_built 构建策略与 restore_base 接线。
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
import { basename, dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const realTestRound = resolve(repoRoot, 'scripts/test-round.sh')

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
  const root = mkdtempSync(join(tmpdir(), 'test-round-selftest-'))
  const binDir = join(root, 'bin')
  const logsDir = join(root, 'logs')
  mkdirSync(binDir, { recursive: true })
  mkdirSync(logsDir, { recursive: true })
  mkdirSync(join(root, 'scripts'), { recursive: true })
  const cleanupHooks = []

  copyFileSync(realTestRound, join(root, 'scripts/test-round.sh'))
  chmodSync(join(root, 'scripts/test-round.sh'), 0o755)
  copyFileSync(join(repoRoot, 'scripts/stack.mjs'), join(root, 'scripts/stack.mjs'))

  // stub CLI 工具：记录 docker/npm 调用顺序，不触碰真实 Docker 守护进程或网络
  writeExecutable(
    join(binDir, 'docker'),
    `#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$TEST_ROUND_DOCKER_LOG"
printf 'COMPOSE_PROJECT_NAME=%s\\n' "\${COMPOSE_PROJECT_NAME:-}" >> "$TEST_ROUND_DOCKER_ENV_LOG"
exit 0
`,
  )
  writeExecutable(
    join(binDir, 'curl'),
    `#!/usr/bin/env bash
if [ "\${TEST_ROUND_WAIT_FOR_VITE:-0}" = "1" ]; then
  for _ in $(seq 1 200); do
    if [ -s "$TEST_ROUND_VITE_PID_FILE" ]; then break; fi
    sleep 0.02
  done
fi
exit 0
`,
  )
  writeExecutable(
    join(binDir, 'jq'),
    `#!/usr/bin/env bash
printf '{}'
`,
  )
  writeExecutable(
    join(binDir, 'npm'),
    `#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$TEST_ROUND_EVENT_LOG"
exit 0
`,
  )
  writeExecutable(
    join(binDir, 'npx'),
    `#!/usr/bin/env bash
printf 'npx %s\\n' "$*" >> "$TEST_ROUND_EVENT_LOG"
printf 'npx-env E2E_BASE_URL=%s PLAYWRIGHT_JSON_OUTPUT_NAME=%s PLAYWRIGHT_JUNIT_OUTPUT_NAME=%s\\n' "\${E2E_BASE_URL:-}" "\${PLAYWRIGHT_JSON_OUTPUT_NAME:-}" "\${PLAYWRIGHT_JUNIT_OUTPUT_NAME:-}" >> "$TEST_ROUND_EVENT_LOG"
exit 0
`,
  )

  // 最小目录与脚本桩：保证 test-round.sh 各阶段都能离线跑通到目标断言点
  mkdirSync(join(root, 'web/node_modules'), { recursive: true })
  writeExecutable(
    join(root, 'web/node_modules/.bin/vite'),
    `#!/usr/bin/env bash
printf 'vite %s\\n' "$*" >> "$TEST_ROUND_EVENT_LOG"
printf '%s\\n' "$$" > "$TEST_ROUND_VITE_PID_FILE"
exec </dev/null >/dev/null 2>&1
trap 'exit 0' TERM INT
while :; do sleep 0.2; done
`,
  )
  writeFile(join(root, 'web/scripts/check-docs.mjs'), 'process.exit(0)\n')
  writeFile(join(root, 'web/test-results/api/junit.xml'), '<testsuite/>\n')
  writeFile(join(root, 'web/test-results/api/report.json'), '{}')
  writeFile(join(root, 'web/tests/e2e-stack/test-results/e2e-stack/report.xml'), '<testsuite/>\n')
  writeFile(join(root, 'web/tests/e2e-stack/test-results/e2e-stack/report.json'), '{}')
  writeFile(join(root, 'web/test-results/compatibility/marker.txt'), 'compat\n')
  writeFile(join(root, 'web/tests/security/test-results/xss-report.json'), '{}')
  writeFile(join(root, 'web/tests/security/test-results/xss-report.xml'), '<testsuite/>\n')

  writeExecutable(
    join(root, 'scripts/compose-baseline-check.sh'),
    `#!/usr/bin/env bash
printf 'baseline-check\\n' >> "$TEST_ROUND_EVENT_LOG"
`,
  )
  writeFile(
    join(root, 'scripts/compose-demo-smoke.mjs'),
    `import { appendFileSync } from 'node:fs'
appendFileSync(process.env.TEST_ROUND_EVENT_LOG, 'demo-smoke\\n')
`,
  )
  writeFile(
    join(root, 'scripts/security-scan.mjs'),
    `import { appendFileSync } from 'node:fs'
appendFileSync(process.env.TEST_ROUND_EVENT_LOG, 'security-scan\\n')
`,
  )
  writeFile(
    join(root, 'scripts/zap-baseline.mjs'),
    `import { appendFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
appendFileSync(process.env.TEST_ROUND_EVENT_LOG, 'zap-baseline:' + (process.env.ZAP_HOME || '') + '\\n')
if (process.env.TEST_ROUND_FAKE_ZAP_FULL === '1') {
  const index = process.argv.indexOf('--out')
  const out = index >= 0 ? process.argv[index + 1] : null
  if (out) {
    mkdirSync(join(out, 'zap-full'), { recursive: true })
    writeFileSync(
      join(out, 'zap-full', 'zap-report.html'),
      process.env.TEST_ROUND_ZAP_FULL_MARKER || '<html>zap</html>',
    )
  }
}
`,
  )

  writeExecutable(
    join(root, 'perf/ops/restore.sh'),
    `#!/usr/bin/env bash
set -euo pipefail
files=$(ls -1 perf/snapshot 2>/dev/null | sort | paste -sd, - || true)
printf 'restore:%s:%s\\n' "\${1:-}" "$files" >> "$TEST_ROUND_EVENT_LOG"
printf 'skip-build:restore:%s:%s\\n' "\${1:-}" "\${SKIP_BUILD:-unset}" >> "$TEST_ROUND_EVENT_LOG"
`,
  )
  writeFile(
    join(root, 'perf/seed.mjs'),
    `import { mkdirSync, writeFileSync } from 'node:fs'
mkdirSync('perf/results', { recursive: true })
writeFileSync('perf/results/seeded.flag', '1')
writeFileSync('perf/results/seed-summary.json', '{}')
`,
  )
  writeExecutable(
    join(root, 'perf/ops/snapshot.sh'),
    `#!/usr/bin/env bash
set -euo pipefail
rm -rf perf/snapshot
mkdir -p perf/snapshot
printf 'gz' > perf/snapshot/postgres.sql.gz
if [ -f perf/results/seeded.flag ]; then
  printf '10k' > perf/snapshot/perf-10k-marker.txt
  printf 'snapshot:10k\\n' >> "$TEST_ROUND_EVENT_LOG"
  printf 'skip-build:snapshot:%s\\n' "\${SKIP_BUILD:-unset}" >> "$TEST_ROUND_EVENT_LOG"
else
  printf 'clean' > perf/snapshot/clean-base-marker.txt
  printf 'snapshot:clean\\n' >> "$TEST_ROUND_EVENT_LOG"
  printf 'skip-build:snapshot:%s\\n' "\${SKIP_BUILD:-unset}" >> "$TEST_ROUND_EVENT_LOG"
fi
`,
  )
  writeExecutable(
    join(root, 'perf/ops/row-counts.sh'),
    `#!/usr/bin/env bash
printf 'skip-build:row-counts:%s\\n' "\${SKIP_BUILD:-unset}" >> "$TEST_ROUND_EVENT_LOG"
echo 0
`,
  )
  writeExecutable(
    join(root, 'perf/ops/round.sh'),
    `#!/usr/bin/env bash
mkdir -p perf/results
printf 'skip-build:round:%s:%s\\n' "\${1:-}" "\${SKIP_BUILD:-unset}" >> "$TEST_ROUND_EVENT_LOG"
printf 'ok' > "perf/results/\${1}.txt"
printf '{}' > "perf/results/\${1}.json"
`,
  )

  return {
    root,
    binDir,
    dockerLog: join(logsDir, 'docker.log'),
    dockerEnvLog: join(logsDir, 'docker-env.log'),
    eventLog: join(logsDir, 'events.log'),
    zapDir: join(root, 'zap-home'),
    baseSnapshot: join(root, 'base-snapshot'),
    outDir: join(root, 'out'),
    vitePidFile: join(logsDir, 'vite.pid'),
    cleanupHooks,
    cleanup() {
      for (const hook of cleanupHooks) {
        try {
          hook()
        } catch {
          // 清理失败不掩盖用例结论
        }
      }
      rmSync(root, { recursive: true, force: true })
    },
  }
}

const ISOLATED_ENV_KEYS = [
  'STACK_PURPOSE',
  'STACK_EXTERNAL',
  'COMPOSE_PROJECT_NAME',
  'POSTGRES_PORT',
  'REDIS_PORT',
  'S3_PORT',
  'S3_CONSOLE_PORT',
  'SERVER_PORT',
  'CLIENT_PORT',
  'DEMO_SUBNET',
  'DEMO_CLIENT_IP',
  'S3_PUBLIC_ENDPOINT',
  'CSP_CONNECT_SRC',
  'DEMO_ORIGIN',
  'E2E_ORIGIN',
  'COMPAT_STATIC_ORIGIN',
  'COMPAT_PROJECTS',
  'BASE_SNAPSHOT',
  'OUT',
  'ZAP_HOME',
  'PERF_TARGET',
  'PERF_FINISHED',
  'FORCE',
  'SKIP_BUILD',
  'API_ROUNDS',
]

function runTestRound(sandbox, subcommand, extraEnv = {}) {
  writeFileSync(sandbox.dockerLog, '', 'utf8')
  writeFileSync(sandbox.dockerEnvLog, '', 'utf8')
  writeFileSync(sandbox.eventLog, '', 'utf8')
  writeFileSync(sandbox.vitePidFile, '', 'utf8')
  const baseEnv = { ...process.env }
  for (const key of ISOLATED_ENV_KEYS) delete baseEnv[key]
  const result = spawnSync('bash', [join(sandbox.root, 'scripts/test-round.sh'), subcommand], {
    cwd: sandbox.root,
    encoding: 'utf8',
    env: {
      ...baseEnv,
      PATH: `${sandbox.binDir}:${process.env.PATH}`,
      TEST_ROUND_DOCKER_LOG: sandbox.dockerLog,
      TEST_ROUND_DOCKER_ENV_LOG: sandbox.dockerEnvLog,
      TEST_ROUND_EVENT_LOG: sandbox.eventLog,
      TEST_ROUND_VITE_PID_FILE: sandbox.vitePidFile,
      ZAP_HOME: sandbox.zapDir,
      COMPOSE_PROJECT_NAME: 'lingshu-it-selftest',
      BASE_SNAPSHOT: sandbox.baseSnapshot,
      OUT: sandbox.outDir,
      ...extraEnv,
    },
  })
  return {
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    dockerCalls: readFileSync(sandbox.dockerLog, 'utf8').split('\n').filter(Boolean),
    events: readFileSync(sandbox.eventLog, 'utf8').split('\n').filter(Boolean),
  }
}

function hasDockerMutation(dockerCalls) {
  return dockerCalls.some((line) => /\bcompose\s+(build|up|down)\b/.test(line))
}

function setupValidZap(sandbox, { executable = true, createScript = true } = {}) {
  mkdirSync(sandbox.zapDir, { recursive: true })
  if (createScript) {
    const zapScript = join(sandbox.zapDir, 'zap.sh')
    writeFileSync(zapScript, '#!/usr/bin/env bash\nexit 0\n', 'utf8')
    chmodSync(zapScript, executable ? 0o755 : 0o644)
  }
}

function setupBaseSnapshot(sandbox, markerName = 'clean-base-marker.txt') {
  mkdirSync(sandbox.baseSnapshot, { recursive: true })
  writeFileSync(join(sandbox.baseSnapshot, 'postgres.sql.gz'), 'gz', 'utf8')
  writeFileSync(join(sandbox.baseSnapshot, markerName), 'clean', 'utf8')
}

function seedWorkSnapshot(sandbox, filename = 'sentinel.txt', content = 'keep-me') {
  const filePath = join(sandbox.root, 'perf/snapshot', filename)
  writeFile(filePath, content)
  return filePath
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

function assertNonZeroExit(res) {
  assert(res.status !== null && res.status !== 0, `期望非零退出，实际 ${res.status}`)
}

function isProcessAlive(pid) {
  try {
    process.kill(pid, 0)
    return true
  } catch {
    return false
  }
}

function resetCallsOf(res) {
  return res.dockerCalls.filter(
    (line) => /\bcompose\s+exec\b/.test(line) && line.includes('attendance_leave'),
  )
}

const zapFailureModes = [
  { mode: 'missing-dir', label: 'ZAP_HOME 不存在', setup: () => {} },
  {
    mode: 'missing-script',
    label: 'ZAP_HOME 存在但缺少 zap.sh',
    setup: (sandbox) => setupValidZap(sandbox, { createScript: false }),
  },
  {
    mode: 'non-executable',
    label: 'zap.sh 不可执行',
    setup: (sandbox) => setupValidZap(sandbox, { executable: false }),
  },
]

for (const subcommand of ['security', 'ci-security']) {
  for (const { label, setup } of zapFailureModes) {
    test(`${subcommand} · ${label}时在 Docker 操作前快速失败`, (sandbox) => {
      setup(sandbox)
      setupBaseSnapshot(sandbox)
      const sentinel = seedWorkSnapshot(sandbox)
      const res = runTestRound(sandbox, subcommand)

      assertNonZeroExit(res)
      assert(
        !hasDockerMutation(res.dockerCalls),
        `不应触发 docker build/up/down：${res.dockerCalls.join('; ')}`,
      )
      assert(
        res.stderr.includes('docs/agents/testing.md') && res.stderr.includes('ZAP_HOME'),
        `错误信息应包含下载配方位置与 ZAP_HOME 覆盖提示，实际：${res.stderr}`,
      )
      assert(existsSync(sentinel), '快速失败不应改动既有工作快照目录')
    })
  }
}

for (const mode of ['missing-dir', 'missing-postgres']) {
  test(`security · BASE_SNAPSHOT (${mode}) 缺失时快速失败且不改动工作快照`, (sandbox) => {
    setupValidZap(sandbox)
    if (mode === 'missing-postgres') {
      mkdirSync(sandbox.baseSnapshot, { recursive: true })
    }
    const sentinel = seedWorkSnapshot(sandbox)
    const res = runTestRound(sandbox, 'security')

    assertNonZeroExit(res)
    assert(
      !hasDockerMutation(res.dockerCalls),
      `不应触发 docker build/up/down：${res.dockerCalls.join('; ')}`,
    )
    assert(
      res.stderr.includes('clean') && res.stderr.includes('ci-security'),
      `错误信息应引导先运行 clean 或改用 ci-security，实际：${res.stderr}`,
    )
    assert(
      existsSync(sentinel) && readFileSync(sentinel, 'utf8') === 'keep-me',
      '快速失败不应改动既有 perf/snapshot',
    )
  })
}

test('perf · BASE_SNAPSHOT 缺失时在 Docker 操作前快速失败且不改动工作快照', (sandbox) => {
  const sentinel = seedWorkSnapshot(sandbox)
  const res = runTestRound(sandbox, 'perf')

  assertNonZeroExit(res)
  assert(
    !hasDockerMutation(res.dockerCalls),
    `不应触发 docker build/up/down：${res.dockerCalls.join('; ')}`,
  )
  assert(
    res.stderr.includes('clean') && !res.stderr.includes('ci-security'),
    `perf 错误信息应引导先运行 clean 且不混入 ci-security，实际：${res.stderr}`,
  )
  assert(existsSync(sentinel), '快速失败不应改动既有 perf/snapshot')
})

test('security · 默认构建只 build 业务镜像而不预先 up --wait，且通过 restore_base 同步干净基线', (sandbox) => {
  setupValidZap(sandbox)
  setupBaseSnapshot(sandbox, 'clean-base-marker.txt')
  seedWorkSnapshot(sandbox, 'stale-10k-marker.txt', 'stale')

  const res = runTestRound(sandbox, 'security')
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(
    res.dockerCalls.some((line) => line === 'compose build lingshu-oa-server client'),
    `期望只构建业务服务镜像，实际 docker 调用：${res.dockerCalls.join('; ')}`,
  )
  assert(
    !res.dockerCalls.some((line) => /\bcompose\s+up\b/.test(line)),
    `不应在快照恢复前预先 docker compose up：${res.dockerCalls.join('; ')}`,
  )
  const restoreEvent = res.events.find((line) => line.startsWith('restore:slow-security.log:'))
  assert(
    restoreEvent &&
      restoreEvent.includes('clean-base-marker.txt') &&
      !restoreEvent.includes('stale-10k-marker.txt'),
    `security 应恢复 BASE_SNAPSHOT 而非残留快照，实际：${restoreEvent}`,
  )
})

test('security · SKIP_BUILD=1 跳过镜像构建并正常恢复基线', (sandbox) => {
  setupValidZap(sandbox)
  setupBaseSnapshot(sandbox, 'clean-base-marker.txt')
  const res = runTestRound(sandbox, 'security', { SKIP_BUILD: '1' })

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(
    !hasDockerMutation(res.dockerCalls),
    `SKIP_BUILD=1 不应调用 docker compose build/up/down：${res.dockerCalls.join('; ')}`,
  )
  const restoreEvent = res.events.find((line) => line.startsWith('restore:slow-security.log:'))
  assert(
    restoreEvent && restoreEvent.includes('clean-base-marker.txt'),
    `security 应通过 restore_base 同步基线，实际：${restoreEvent}`,
  )
  assert(
    res.events.includes('skip-build:restore:slow-security.log:1'),
    `SKIP_BUILD=1 应透传到 perf/ops/restore.sh，实际事件：${res.events.join('; ')}`,
  )
})

test('perf · 调用 restore_base 同步基线后再恢复', (sandbox) => {
  setupBaseSnapshot(sandbox, 'clean-base-marker.txt')
  seedWorkSnapshot(sandbox, 'stale-old-marker.txt', 'stale')

  const res = runTestRound(sandbox, 'perf')
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const restoreEvent = res.events.find((line) => line.startsWith('restore:slow-seed.log:'))
  assert(
    restoreEvent &&
      restoreEvent.includes('clean-base-marker.txt') &&
      !restoreEvent.includes('stale-old-marker.txt'),
    `perf 应先 restore_base 再 restore.sh，实际：${restoreEvent}`,
  )
})

test('perf · SKIP_BUILD=1 完整透传到全部 perf/ops 子脚本', (sandbox) => {
  setupBaseSnapshot(sandbox, 'clean-base-marker.txt')
  const res = runTestRound(sandbox, 'perf', { SKIP_BUILD: '1' })

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const events = res.events
  assert(
    events.includes('skip-build:restore:slow-seed.log:1'),
    `restore.sh 应收到 SKIP_BUILD=1：${events.join('; ')}`,
  )
  assert(
    events.includes('skip-build:snapshot:1'),
    `snapshot.sh 应收到 SKIP_BUILD=1：${events.join('; ')}`,
  )
  assert(
    events.includes('skip-build:row-counts:1'),
    `row-counts.sh 应收到 SKIP_BUILD=1：${events.join('; ')}`,
  )
  const roundEvents = events.filter((line) => line.startsWith('skip-build:round:'))
  assert(
    roundEvents.length === 7 && roundEvents.every((line) => line.endsWith(':1')),
    `round.sh 应收到 SKIP_BUILD=1：${roundEvents.join('; ')}`,
  )
})

test('clean · 干净起栈、基线检查、冒烟与基线快照写入 BASE_SNAPSHOT', (sandbox) => {
  seedWorkSnapshot(sandbox, 'stale-old.txt', 'stale')
  const res = runTestRound(sandbox, 'clean')

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const downIndex = res.dockerCalls.indexOf('compose down --volumes --remove-orphans')
  const upIndex = res.dockerCalls.indexOf('compose up -d --build --wait')
  assert(
    downIndex >= 0 && upIndex > downIndex,
    `clean 应先 down --volumes 再 up --build --wait，实际：${res.dockerCalls.join('; ')}`,
  )
  assert(
    !res.dockerCalls.some((line) => /\bcompose\s+build\b/.test(line)),
    `clean 的 up --build 不应再单独 compose build：${res.dockerCalls.join('; ')}`,
  )
  assert(resetCallsOf(res).length === 0, `clean 不应触发考勤重置：${res.dockerCalls.join('; ')}`)
  const baselineIndex = res.events.indexOf('baseline-check')
  const smokeIndex = res.events.indexOf('demo-smoke')
  const snapshotIndex = res.events.indexOf('snapshot:clean')
  assert(
    baselineIndex >= 0 && smokeIndex > baselineIndex && snapshotIndex > smokeIndex,
    `clean 应按基线检查 → 冒烟 → 快照执行，实际事件：${res.events.join('; ')}`,
  )
  assert(
    existsSync(join(sandbox.baseSnapshot, 'postgres.sql.gz')),
    'clean 应产出基线快照 postgres.sql.gz',
  )
  assert(
    existsSync(join(sandbox.baseSnapshot, 'clean-base-marker.txt')),
    'BASE_SNAPSHOT 应来自 clean 快照',
  )
  assert(
    !existsSync(join(sandbox.baseSnapshot, 'stale-old.txt')),
    'BASE_SNAPSHOT 不应包含旧工作快照残留',
  )
  assert(existsSync(join(sandbox.outDir, 'timings.tsv')), 'clean 应写入 timings.tsv')
})

test('api · 默认跑两轮接口套件、重置考勤并归档证据', (sandbox) => {
  const res = runTestRound(sandbox, 'api')

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const upCalls = res.dockerCalls.filter((line) => /\bcompose\s+up\b/.test(line))
  assert(
    upCalls.length === 1 && upCalls[0] === 'compose up -d --build --wait lingshu-oa-server client',
    `api 应只构建拉起业务服务一次，实际：${res.dockerCalls.join('; ')}`,
  )
  assert(
    resetCallsOf(res).length === 1,
    `api 应先重置考勤测试数据，实际：${res.dockerCalls.join('; ')}`,
  )
  const apiCalls = res.events.filter((line) => line === '--prefix web run test:api')
  assert(
    apiCalls.length === 2,
    `api 默认应跑 API_ROUNDS=2 轮接口套件，实际事件：${res.events.join('; ')}`,
  )
  assert(existsSync(join(sandbox.outDir, 'api/junit.xml')), 'api 应归档 junit.xml')
  assert(existsSync(join(sandbox.outDir, 'api/summary.json')), 'api 应归档 summary.json')
})

test('api · API_ROUNDS=1 只跑一轮接口套件', (sandbox) => {
  const res = runTestRound(sandbox, 'api', { API_ROUNDS: '1' })

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const apiCalls = res.events.filter((line) => line === '--prefix web run test:api')
  assert(
    apiCalls.length === 1,
    `API_ROUNDS=1 应只跑一轮接口套件，实际事件：${res.events.join('; ')}`,
  )
})

test('functional · 真栈功能套件重置考勤并归档证据', (sandbox) => {
  const res = runTestRound(sandbox, 'functional')

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const upCalls = res.dockerCalls.filter((line) => /\bcompose\s+up\b/.test(line))
  assert(
    upCalls.length === 1 && upCalls[0] === 'compose up -d --build --wait lingshu-oa-server client',
    `functional 应只构建拉起业务服务一次，实际：${res.dockerCalls.join('; ')}`,
  )
  assert(
    resetCallsOf(res).length === 1,
    `functional 应先重置考勤测试数据，实际：${res.dockerCalls.join('; ')}`,
  )
  const stackCalls = res.events.filter((line) => line === '--prefix web run test:e2e:stack')
  assert(
    stackCalls.length === 1,
    `functional 应跑一次 e2e-stack，实际事件：${res.events.join('; ')}`,
  )
  assert(
    !res.events.some((line) => line.includes('test:api')),
    `functional 不应跑接口套件，实际事件：${res.events.join('; ')}`,
  )
  assert(existsSync(join(sandbox.outDir, 'functional/junit.xml')), 'functional 应归档 junit.xml')
  assert(
    existsSync(join(sandbox.outDir, 'functional/summary.json')),
    'functional 应归档 summary.json',
  )
})

test('compat · 兼容矩阵与真栈 smoke 归档证据', (sandbox) => {
  const res = runTestRound(sandbox, 'compat')

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const upCalls = res.dockerCalls.filter((line) => /\bcompose\s+up\b/.test(line))
  assert(
    upCalls.length === 1 && upCalls[0] === 'compose up -d --build --wait lingshu-oa-server client',
    `compat 应只构建拉起业务服务一次，实际：${res.dockerCalls.join('; ')}`,
  )
  const npxLines = res.events.filter((line) => line.startsWith('npx playwright test'))
  assert(
    npxLines.length === 1 && npxLines[0].includes('--reporter=list,json,junit'),
    `compat 应跑一次带 reporter 的 Playwright 兼容矩阵，实际事件：${res.events.join('; ')}`,
  )
  assert(
    !npxLines[0].includes('--project='),
    `未设置 COMPAT_PROJECTS 时应跑全部 project：${npxLines[0]}`,
  )
  const envLine = res.events.find((line) => line.startsWith('npx-env '))
  assert(
    envLine &&
      envLine.includes('E2E_BASE_URL=http://127.0.0.1:9530') &&
      envLine.includes('PLAYWRIGHT_JSON_OUTPUT_NAME=test-results/compatibility/report.json') &&
      envLine.includes('PLAYWRIGHT_JUNIT_OUTPUT_NAME=test-results/compatibility/report.xml'),
    `compat 应向兼容矩阵透传默认入口与报告路径，实际：${envLine}`,
  )
  const stackCalls = res.events.filter((line) => line === '--prefix web run test:e2e:stack')
  assert(stackCalls.length === 1, `compat 应跑一次真栈 smoke，实际事件：${res.events.join('; ')}`)
  assert(existsSync(join(sandbox.outDir, 'compat/marker.txt')), 'compat 应归档兼容矩阵产物')
  assert(
    existsSync(join(sandbox.outDir, 'compat/e2e-stack-junit.xml')),
    'compat 应归档 e2e-stack junit',
  )
})

test('compat · COMPAT_PROJECTS 与 E2E_ORIGIN 透传给兼容矩阵', (sandbox) => {
  const res = runTestRound(sandbox, 'compat', {
    COMPAT_PROJECTS: 'desktop-webkit mobile-webkit',
    E2E_ORIGIN: 'http://127.0.0.1:19530',
  })

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const npxLine = res.events.find((line) => line.startsWith('npx playwright test'))
  assert(
    npxLine &&
      npxLine.includes('--project=desktop-webkit') &&
      npxLine.includes('--project=mobile-webkit'),
    `compat 应按 COMPAT_PROJECTS 透传 --project，实际：${npxLine}`,
  )
  const envLine = res.events.find((line) => line.startsWith('npx-env '))
  assert(
    envLine && envLine.includes('E2E_BASE_URL=http://127.0.0.1:19530'),
    `compat 应把 E2E_ORIGIN 作为 E2E_BASE_URL 传入，实际：${envLine}`,
  )
})

test('compat-static · 离线构建预览并按派生端口跑兼容矩阵、退出清理预览进程', (sandbox) => {
  const res = runTestRound(sandbox, 'compat-static', {
    COMPAT_STATIC_ORIGIN: 'http://127.0.0.1:4317',
    COMPAT_PROJECTS: 'desktop-1440-chromium',
    TEST_ROUND_WAIT_FOR_VITE: '1',
  })

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  assert(
    res.dockerCalls.length === 0,
    `compat-static 不应依赖 Docker：${res.dockerCalls.join('; ')}`,
  )
  assert(
    res.events.includes('--prefix web run build:prod'),
    `compat-static 应先执行 build:prod，实际事件：${res.events.join('; ')}`,
  )
  const viteLine = res.events.find((line) => line.startsWith('vite '))
  assert(
    viteLine === 'vite preview --host 127.0.0.1 --port 4317 --strictPort',
    `vite preview 应按 COMPAT_STATIC_ORIGIN 端口启动，实际：${viteLine}`,
  )
  const npxLine = res.events.find((line) => line.startsWith('npx playwright test'))
  assert(
    npxLine && npxLine.includes('--project=desktop-1440-chromium'),
    `compat-static 应运行兼容矩阵，实际：${npxLine}`,
  )
  const envLine = res.events.find((line) => line.startsWith('npx-env '))
  assert(
    envLine && envLine.includes('E2E_BASE_URL=http://127.0.0.1:4317'),
    `compat-static 应把预览入口作为 E2E_BASE_URL 传入，实际：${envLine}`,
  )
  assert(existsSync(join(sandbox.outDir, 'compat/marker.txt')), 'compat-static 应归档兼容矩阵产物')
  assert(existsSync(sandbox.vitePidFile), 'vite preview 应已启动并记录 pid')
  const pidText = readFileSync(sandbox.vitePidFile, 'utf8').trim()
  const pid = Number(pidText)
  assert(Number.isInteger(pid) && pid > 0, `vite preview pid 非法：${pidText}`)
  sandbox.cleanupHooks.push(() => {
    if (isProcessAlive(pid)) {
      try {
        process.kill(pid, 'SIGKILL')
      } catch {
        // 已退出
      }
    }
  })
  assert(!isProcessAlive(pid), `vite preview 进程 ${pid} 应在退出时清理`)
})

test('ci-stack · 干净起栈一次构建、基线冒烟后跑两轮接口与功能并重置考勤', (sandbox) => {
  const res = runTestRound(sandbox, 'ci-stack')

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const downCalls = res.dockerCalls.filter(
    (line) => line === 'compose down --volumes --remove-orphans',
  )
  assert(downCalls.length === 1, `ci-stack 应先销毁卷干净起栈，实际：${res.dockerCalls.join('; ')}`)
  const upCalls = res.dockerCalls.filter((line) => /\bcompose\s+up\b/.test(line))
  assert(
    upCalls.length === 1 && upCalls[0] === 'compose up -d --build --wait',
    `ci-stack 整轮只应构建起栈一次，实际：${res.dockerCalls.join('; ')}`,
  )
  assert(
    !res.dockerCalls.some((line) => /\bcompose\s+build\b/.test(line)),
    `ci-stack 的 up --build 不应再单独 compose build：${res.dockerCalls.join('; ')}`,
  )
  const baselineIndex = res.events.indexOf('baseline-check')
  const smokeIndex = res.events.indexOf('demo-smoke')
  assert(
    baselineIndex >= 0 && smokeIndex > baselineIndex,
    `ci-stack 应先基线检查再冒烟，实际事件：${res.events.join('; ')}`,
  )
  assert(
    resetCallsOf(res).length === 2,
    `ci-stack 的 api / functional 两段都应重置考勤测试数据，实际：${res.dockerCalls.join('; ')}`,
  )
  const apiCalls = res.events.filter((line) => line === '--prefix web run test:api')
  assert(apiCalls.length === 2, `ci-stack 接口默认应跑两轮，实际事件：${res.events.join('; ')}`)
  const stackCalls = res.events.filter((line) => line === '--prefix web run test:e2e:stack')
  assert(stackCalls.length === 1, `ci-stack 应跑一次功能套件，实际事件：${res.events.join('; ')}`)
  assert(existsSync(join(sandbox.outDir, 'api/summary.json')), 'ci-stack 应归档接口证据')
  assert(existsSync(join(sandbox.outDir, 'functional/summary.json')), 'ci-stack 应归档功能套件证据')
})

test('fast · 复用卷前重置考勤测试数据且只构建一次', (sandbox) => {
  const res = runTestRound(sandbox, 'fast')

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const upCalls = res.dockerCalls.filter((line) => /\bcompose\s+up\b/.test(line))
  assert(
    upCalls.length === 1 && upCalls[0] === 'compose up -d --build --wait lingshu-oa-server client',
    `fast 流程只应在起栈时执行一次 compose up：${upCalls.join('; ')}`,
  )
  assert(
    !res.dockerCalls.some((line) => /\bcompose\s+down\b/.test(line)),
    `fast 应复用卷而不是销毁卷：${res.dockerCalls.join('; ')}`,
  )
  const resetCalls = resetCallsOf(res)
  assert(
    resetCalls.length === 2,
    `fast 的 api / functional 两段都应先重置考勤测试数据（#531），实际：${res.dockerCalls.join('; ')}`,
  )
  assert(
    resetCalls[0].includes('exec -T postgres') &&
      resetCalls[0].includes('POSTGRES_PASSWORD') &&
      resetCalls[0].includes('psql') &&
      resetCalls[0].includes('attst%'),
    `考勤重置应使用 postgres 容器与容器内 DB 凭据并清理 attst 一次性用户：${resetCalls[0]}`,
  )
  const apiCalls = res.events.filter((line) => line === '--prefix web run test:api')
  assert(
    apiCalls.length === 1,
    `fast 应强制 API_ROUNDS=1 只跑一轮接口套件，实际事件：${res.events.join('; ')}`,
  )
  const stackCalls = res.events.filter((line) => line === '--prefix web run test:e2e:stack')
  assert(stackCalls.length === 1, `fast 应跑一次功能套件，实际事件：${res.events.join('; ')}`)
  assert(existsSync(join(sandbox.outDir, 'api/summary.json')), 'fast 应归档接口证据')
  assert(existsSync(join(sandbox.outDir, 'functional/summary.json')), 'fast 应归档功能套件证据')
})

test('security · 同日重跑完整 ZAP 证据只保留一层 zap-full', (sandbox) => {
  setupValidZap(sandbox)
  setupBaseSnapshot(sandbox)

  const round = `test-round-selftest-${basename(sandbox.root)}`
  const outDir = join(sandbox.root, 'docs/testing/evidence', round)
  const fullDir = join('/tmp/security-evidence-full', round)
  sandbox.cleanupHooks.push(() => rmSync(fullDir, { recursive: true, force: true }))

  for (const marker of ['first-run', 'second-run']) {
    const res = runTestRound(sandbox, 'security', {
      OUT: outDir,
      FORCE: '1',
      TEST_ROUND_FAKE_ZAP_FULL: '1',
      TEST_ROUND_ZAP_FULL_MARKER: marker,
    })
    assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
    const report = join(fullDir, 'zap-full', 'zap-report.html')
    assert(existsSync(report), `完整 ZAP 报告应位于 ${report}`)
    assert(!existsSync(join(fullDir, 'zap-full', 'zap-full')), '同日重跑不得嵌套 zap-full/zap-full')
    assert(readFileSync(report, 'utf8') === marker, '重跑应更新完整 ZAP 报告内容')
  }
  assert(!existsSync(join(outDir, 'security/zap-full')), '完整报告应已移出入口证据目录')
})

test('all · 安全轮跳过同轮重复构建且不被性能轮 10k 快照污染', (sandbox) => {
  setupValidZap(sandbox)
  const res = runTestRound(sandbox, 'all')

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const buildCalls = res.dockerCalls.filter((line) => /\bcompose\s+build\b/.test(line))
  const upCalls = res.dockerCalls.filter((line) => /\bcompose\s+up\b/.test(line))
  assert(
    buildCalls.length === 0,
    `all 流程已有 clean 阶段 up --build，后续不应再 compose build：${buildCalls.join('; ')}`,
  )
  assert(
    upCalls.length === 1,
    `all 流程只应在 clean 阶段执行一次 compose up：${upCalls.join('; ')}`,
  )

  const secRestore = res.events.find((line) => line.startsWith('restore:slow-security.log:'))
  assert(
    secRestore &&
      secRestore.includes('clean-base-marker.txt') &&
      !secRestore.includes('perf-10k-marker.txt'),
    `all 流程中安全轮不得误用性能轮 10k 快照，实际：${secRestore}`,
  )
  assert(
    readdirSync(join(sandbox.root, 'perf/snapshot')).includes('clean-base-marker.txt'),
    '安全轮 restore_base 后 perf/snapshot 应为干净基线',
  )
})

test('STACK_EXTERNAL=1 · 外部服务不可被测试重置（拒绝 down --volumes）', (sandbox) => {
  const res = runTestRound(sandbox, 'clean', { STACK_EXTERNAL: '1' })
  assert(res.status !== 0, `外部服务模式 clean 应失败，实际 ${res.status}`)
  assert(
    res.stderr.includes('STACK_EXTERNAL') && res.stderr.includes('拒绝'),
    `应说明外部服务不可重置：${res.stderr}`,
  )
  assert(
    !hasDockerMutation(res.dockerCalls),
    `外部服务不应执行 docker compose 变更：${res.dockerCalls.join('; ')}`,
  )
})

test('隔离归属 · 本地未指定项目名时清理只作用于 lingshu-it-* 隔离栈', (sandbox) => {
  const res = runTestRound(sandbox, 'clean', { COMPOSE_PROJECT_NAME: '' })
  assert(res.status === 0, `隔离栈 clean 应成功：${res.stderr}`)
  const envLines = readFileSync(sandbox.dockerEnvLog, 'utf8').split('\n').filter(Boolean)
  assert(
    envLines.length > 0 && envLines.every((line) => /^COMPOSE_PROJECT_NAME=lingshu-it-/.test(line)),
    `docker compose 调用应全部带 lingshu-it-* 隔离项目名：${envLines.join('; ')}`,
  )
})

if (failures.length) {
  console.error('test-round 离线自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`test-round self-test ok (${passed} cases)`)
