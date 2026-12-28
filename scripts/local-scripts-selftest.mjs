#!/usr/bin/env node
// 本地开发工具链离线自测（#537）：
// - Makefile dev：后台子进程（后端 mvn/java、前端 npm）任一失败必须让 make 非零退出并尽快收掉另一个，
//   不能 `cmd &` 后吞掉退出码；成功时退出 0。
// 依赖仅 Node 与系统 make/sleep；mvn/java/npm 全部用 stub 替代，不启动真实服务。
import { spawnSync } from 'node:child_process'
import {
  chmodSync,
  copyFileSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')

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
  const root = mkdtempSync(join(tmpdir(), 'local-scripts-selftest-'))
  const binDir = join(root, 'bin')
  const logsDir = join(root, 'logs')
  const pidsDir = join(root, 'pids')
  const tmpDir = join(root, 'tmp')
  mkdirSync(binDir, { recursive: true })
  mkdirSync(logsDir, { recursive: true })
  mkdirSync(pidsDir, { recursive: true })
  mkdirSync(tmpDir, { recursive: true })
  mkdirSync(join(root, 'server'), { recursive: true })
  mkdirSync(join(root, 'web'), { recursive: true })
  copyFileSync(join(repoRoot, 'Makefile'), join(root, 'Makefile'))

  // stub mvn：模拟后端 install；MVN_EXIT 非零时直接失败
  writeExecutable(
    join(binDir, 'mvn'),
    `#!/usr/bin/env bash
printf 'mvn %s\\n' "$*" >> "$STUB_LOG"
exit "\${MVN_EXIT:-0}"
`,
  )
  // stub java：模拟常驻后端；收到 TERM 退出
  writeExecutable(
    join(binDir, 'java'),
    `#!/usr/bin/env bash
printf 'java %s\\n' "$*" >> "$STUB_LOG"
printf '%s\\n' "$$" > "$STUB_PIDS/java.pid"
trap 'exit 143' TERM INT
sleep_seconds="\${JAVA_SLEEP:-0}"
if [ "$sleep_seconds" -gt 0 ]; then
  end=$((SECONDS + sleep_seconds))
  while [ "$SECONDS" -lt "$end" ]; do sleep 0.1; done
fi
exit "\${JAVA_EXIT:-0}"
`,
  )
  // stub npm：模拟 dev server；收到 TERM 退出
  writeExecutable(
    join(binDir, 'npm'),
    `#!/usr/bin/env bash
printf 'npm %s\\n' "$*" >> "$STUB_LOG"
printf '%s\\n' "$$" > "$STUB_PIDS/npm.pid"
trap 'exit 143' TERM INT
sleep_seconds="\${NPM_SLEEP:-0}"
if [ "$sleep_seconds" -gt 0 ]; then
  end=$((SECONDS + sleep_seconds))
  while [ "$SECONDS" -lt "$end" ]; do sleep 0.1; done
fi
exit "\${NPM_EXIT:-0}"
`,
  )

  return {
    root,
    binDir,
    tmpDir,
    pidsDir,
    logFile: join(logsDir, 'stub.log'),
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

function cleanEnv(sandbox, extraEnv = {}) {
  const env = { ...process.env }
  for (const key of [
    'MAKEFLAGS',
    'MAKELEVEL',
    'MFLAGS',
    'MVN_EXIT',
    'JAVA_SLEEP',
    'JAVA_EXIT',
    'NPM_SLEEP',
    'NPM_EXIT',
  ]) {
    delete env[key]
  }
  return {
    ...env,
    PATH: `${sandbox.binDir}:${process.env.PATH}`,
    TMPDIR: sandbox.tmpDir,
    STUB_LOG: sandbox.logFile,
    STUB_PIDS: sandbox.pidsDir,
    ...extraEnv,
  }
}

function isAlive(pid) {
  try {
    process.kill(pid, 0)
    return true
  } catch {
    return false
  }
}

function waitDead(pidFile, timeoutMs = 1500) {
  const started = Date.now()
  while (Date.now() - started < timeoutMs) {
    if (!existsSync(pidFile)) return true
    const pid = Number(readFileSync(pidFile, 'utf8').trim())
    if (!Number.isInteger(pid) || pid <= 0 || !isAlive(pid)) return true
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 50)
  }
  return false
}

function runMakeDev(sandbox, extraEnv = {}, timeout = 8000) {
  writeFile(sandbox.logFile, '')
  const started = Date.now()
  const result = spawnSync('make', ['-f', 'Makefile', 'dev'], {
    cwd: sandbox.root,
    env: cleanEnv(sandbox, extraEnv),
    encoding: 'utf8',
    timeout,
  })
  return {
    status: result.status,
    signal: result.signal,
    error: result.error,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    durationMs: Date.now() - started,
    log: readFileSync(sandbox.logFile, 'utf8'),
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

// ---------------------------------------------------------------------------
// Makefile dev
// ---------------------------------------------------------------------------

test('Makefile dev · 子进程都成功时退出 0', (sandbox) => {
  const res = runMakeDev(sandbox)
  assert(res.error?.code !== 'ETIMEDOUT', 'dev 正常退出不应超时')
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stdout}\n${res.stderr}`)
  assert(res.log.includes('mvn -B'), `应启动后端构建：${res.log}`)
  assert(res.log.includes('java -jar'), `应启动后端服务：${res.log}`)
  assert(res.log.includes('npm --prefix web run dev'), `应启动前端 dev：${res.log}`)
})

test('Makefile dev · 后端失败时尽快失败并收掉前端', (sandbox) => {
  const res = runMakeDev(sandbox, { MVN_EXIT: '3', NPM_SLEEP: '30' }, 6000)
  assert(res.error?.code !== 'ETIMEDOUT', '后端失败后 make 不应等待 30 秒的前端子进程')
  assert(
    res.status !== null && res.status !== 0,
    `子进程失败应让 make 非零退出，实际 ${res.status}`,
  )
  assert(waitDead(join(sandbox.pidsDir, 'npm.pid')), '后端失败后应终止仍在运行的前端子进程')
})

test('Makefile dev · 前端失败时尽快失败并收掉后端', (sandbox) => {
  const res = runMakeDev(sandbox, { NPM_EXIT: '7', JAVA_SLEEP: '30' }, 6000)
  assert(res.error?.code !== 'ETIMEDOUT', '前端失败后 make 不应等待 30 秒的后端子进程')
  assert(
    res.status !== null && res.status !== 0,
    `子进程失败应让 make 非零退出，实际 ${res.status}`,
  )
  assert(waitDead(join(sandbox.pidsDir, 'java.pid')), '前端失败后应终止仍在运行的后端子进程')
})

if (failures.length) {
  console.error('本地开发工具链离线自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`local scripts self-test ok (${passed} cases)`)
