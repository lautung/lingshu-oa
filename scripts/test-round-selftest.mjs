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
import { dirname, join, resolve } from 'node:path'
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

  copyFileSync(realTestRound, join(root, 'scripts/test-round.sh'))
  chmodSync(join(root, 'scripts/test-round.sh'), 0o755)

  // stub CLI 工具：记录 docker/npm 调用顺序，不触碰真实 Docker 守护进程或网络
  writeExecutable(
    join(binDir, 'docker'),
    `#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$TEST_ROUND_DOCKER_LOG"
exit 0
`,
  )
  writeExecutable(
    join(binDir, 'curl'),
    `#!/usr/bin/env bash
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
exit 0
`,
  )

  // 最小目录与脚本桩：保证 test-round.sh 各阶段都能离线跑通到目标断言点
  mkdirSync(join(root, 'web/node_modules'), { recursive: true })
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
  writeFile(join(root, 'scripts/compose-demo-smoke.mjs'), 'process.exit(0)\n')
  writeFile(
    join(root, 'scripts/security-scan.mjs'),
    `import { appendFileSync } from 'node:fs'
appendFileSync(process.env.TEST_ROUND_EVENT_LOG, 'security-scan\\n')
`,
  )
  writeFile(
    join(root, 'scripts/zap-baseline.mjs'),
    `import { appendFileSync } from 'node:fs'
appendFileSync(process.env.TEST_ROUND_EVENT_LOG, \`zap-baseline:\${process.env.ZAP_HOME || ''}\\n\`)
`,
  )

  writeExecutable(
    join(root, 'perf/ops/restore.sh'),
    `#!/usr/bin/env bash
set -euo pipefail
files=$(ls -1 perf/snapshot 2>/dev/null | sort | paste -sd, - || true)
printf 'restore:%s:%s\\n' "\${1:-}" "$files" >> "$TEST_ROUND_EVENT_LOG"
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
printf 'gz' > perf/snapshot/mysql.sql.gz
if [ -f perf/results/seeded.flag ]; then
  printf '10k' > perf/snapshot/perf-10k-marker.txt
  printf 'snapshot:10k\\n' >> "$TEST_ROUND_EVENT_LOG"
else
  printf 'clean' > perf/snapshot/clean-base-marker.txt
  printf 'snapshot:clean\\n' >> "$TEST_ROUND_EVENT_LOG"
fi
`,
  )
  writeExecutable(join(root, 'perf/ops/row-counts.sh'), '#!/usr/bin/env bash\necho 0\n')
  writeExecutable(
    join(root, 'perf/ops/round.sh'),
    `#!/usr/bin/env bash
mkdir -p perf/results
printf 'ok' > "perf/results/\${1}.txt"
printf '{}' > "perf/results/\${1}.json"
`,
  )

  return {
    root,
    binDir,
    dockerLog: join(logsDir, 'docker.log'),
    eventLog: join(logsDir, 'events.log'),
    zapDir: join(root, 'zap-home'),
    baseSnapshot: join(root, 'base-snapshot'),
    outDir: join(root, 'out'),
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

function runTestRound(sandbox, subcommand, extraEnv = {}) {
  writeFileSync(sandbox.dockerLog, '', 'utf8')
  writeFileSync(sandbox.eventLog, '', 'utf8')
  const result = spawnSync('bash', [join(sandbox.root, 'scripts/test-round.sh'), subcommand], {
    cwd: sandbox.root,
    encoding: 'utf8',
    env: {
      ...process.env,
      PATH: `${sandbox.binDir}:${process.env.PATH}`,
      TEST_ROUND_DOCKER_LOG: sandbox.dockerLog,
      TEST_ROUND_EVENT_LOG: sandbox.eventLog,
      ZAP_HOME: sandbox.zapDir,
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
  writeFileSync(join(sandbox.baseSnapshot, 'mysql.sql.gz'), 'gz', 'utf8')
  writeFileSync(join(sandbox.baseSnapshot, markerName), 'clean', 'utf8')
}

function seedSentinelWorkSnapshot(sandbox) {
  const workSnap = join(sandbox.root, 'perf/snapshot')
  mkdirSync(workSnap, { recursive: true })
  writeFileSync(join(workSnap, 'sentinel.txt'), 'keep-me', 'utf8')
  return join(workSnap, 'sentinel.txt')
}

const failures = []

function test(name, fn) {
  const sandbox = createSandbox()
  try {
    fn(sandbox)
  } catch (error) {
    failures.push(`✗ ${name}：${error.message}`)
  } finally {
    sandbox.cleanup()
  }
}

function assert(condition, message) {
  if (!condition) throw new Error(message)
}

for (const subcommand of ['security', 'ci-security']) {
  test(`${subcommand} · ZAP_HOME 不存在时在 Docker 操作前快速失败`, (sandbox) => {
    setupBaseSnapshot(sandbox)
    const sentinel = seedSentinelWorkSnapshot(sandbox)
    const res = runTestRound(sandbox, subcommand)

    assert(res.status !== 0, `期望非零退出，实际 ${res.status}`)
    assert(!hasDockerMutation(res.dockerCalls), `不应触发 docker build/up/down：${res.dockerCalls.join('; ')}`)
    assert(
      res.stderr.includes('docs/agents/testing.md') && res.stderr.includes('ZAP_HOME'),
      `错误信息应包含下载配方位置与 ZAP_HOME 覆盖提示，实际：${res.stderr}`,
    )
    assert(existsSync(sentinel), '快速失败不应改动既有工作快照目录')
  })

  test(`${subcommand} · ZAP_HOME 存在但缺少 zap.sh 时快速失败`, (sandbox) => {
    setupValidZap(sandbox, { createScript: false })
    setupBaseSnapshot(sandbox)
    const sentinel = seedSentinelWorkSnapshot(sandbox)
    const res = runTestRound(sandbox, subcommand)

    assert(res.status !== 0, `期望非零退出，实际 ${res.status}`)
    assert(!hasDockerMutation(res.dockerCalls), `不应触发 docker build/up/down：${res.dockerCalls.join('; ')}`)
    assert(
      res.stderr.includes('docs/agents/testing.md') && res.stderr.includes('ZAP_HOME'),
      `错误信息应包含下载配方位置与 ZAP_HOME 覆盖提示，实际：${res.stderr}`,
    )
    assert(existsSync(sentinel), '快速失败不应改动既有工作快照目录')
  })

  test(`${subcommand} · zap.sh 不可执行时快速失败`, (sandbox) => {
    setupValidZap(sandbox, { executable: false })
    setupBaseSnapshot(sandbox)
    const sentinel = seedSentinelWorkSnapshot(sandbox)
    const res = runTestRound(sandbox, subcommand)

    assert(res.status !== 0, `期望非零退出，实际 ${res.status}`)
    assert(!hasDockerMutation(res.dockerCalls), `不应触发 docker build/up/down：${res.dockerCalls.join('; ')}`)
    assert(
      res.stderr.includes('docs/agents/testing.md') && res.stderr.includes('ZAP_HOME'),
      `错误信息应包含下载配方位置与 ZAP_HOME 覆盖提示，实际：${res.stderr}`,
    )
    assert(existsSync(sentinel), '快速失败不应改动既有工作快照目录')
  })
}

for (const mode of ['missing-dir', 'missing-mysql']) {
  test(`security · BASE_SNAPSHOT (${mode}) 缺失时快速失败且不改动工作快照`, (sandbox) => {
    setupValidZap(sandbox)
    if (mode === 'missing-mysql') {
      mkdirSync(sandbox.baseSnapshot, { recursive: true })
    }
    const sentinel = seedSentinelWorkSnapshot(sandbox)
    const res = runTestRound(sandbox, 'security')

    assert(res.status !== 0, `期望非零退出，实际 ${res.status}`)
    assert(!hasDockerMutation(res.dockerCalls), `不应触发 docker build/up/down：${res.dockerCalls.join('; ')}`)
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
  const sentinel = seedSentinelWorkSnapshot(sandbox)
  const res = runTestRound(sandbox, 'perf')

  assert(res.status !== 0, `期望非零退出，实际 ${res.status}`)
  assert(!hasDockerMutation(res.dockerCalls), `不应触发 docker build/up/down：${res.dockerCalls.join('; ')}`)
  assert(existsSync(sentinel), '快速失败不应改动既有 perf/snapshot')
})

test('security · 默认构建只 build 业务镜像而不预先 up --wait，且通过 restore_base 同步干净基线', (sandbox) => {
  setupValidZap(sandbox)
  setupBaseSnapshot(sandbox, 'clean-base-marker.txt')
  const staleSnap = join(sandbox.root, 'perf/snapshot')
  mkdirSync(staleSnap, { recursive: true })
  writeFileSync(join(staleSnap, 'stale-10k-marker.txt'), 'stale', 'utf8')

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
  assert(!hasDockerMutation(res.dockerCalls), `SKIP_BUILD=1 不应调用 docker compose build/up/down：${res.dockerCalls.join('; ')}`)
  const restoreEvent = res.events.find((line) => line.startsWith('restore:slow-security.log:'))
  assert(
    restoreEvent && restoreEvent.includes('clean-base-marker.txt'),
    `security 应通过 restore_base 同步基线，实际：${restoreEvent}`,
  )
})

test('perf · 调用 restore_base 同步基线后再恢复', (sandbox) => {
  setupBaseSnapshot(sandbox, 'clean-base-marker.txt')
  const staleSnap = join(sandbox.root, 'perf/snapshot')
  mkdirSync(staleSnap, { recursive: true })
  writeFileSync(join(staleSnap, 'stale-old-marker.txt'), 'stale', 'utf8')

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

test('all · 安全轮跳过同轮重复构建且不被性能轮 10k 快照污染', (sandbox) => {
  setupValidZap(sandbox)
  const res = runTestRound(sandbox, 'all')

  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
  const buildCalls = res.dockerCalls.filter((line) => /\bcompose\s+build\b/.test(line))
  const upCalls = res.dockerCalls.filter((line) => /\bcompose\s+up\b/.test(line))
  assert(buildCalls.length === 0, `all 流程已有 clean 阶段 up --build，后续不应再 compose build：${buildCalls.join('; ')}`)
  assert(upCalls.length === 1, `all 流程只应在 clean 阶段执行一次 compose up：${upCalls.join('; ')}`)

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

if (failures.length) {
  console.error('test-round 离线自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log('test-round self-test ok (12 cases)')
