#!/usr/bin/env node
// 本地开发工具链离线自测（#537）：
// - Makefile dev：后台子进程（后端 mvn/java、前端 npm）任一失败必须让 make 非零退出并尽快收掉另一个，
//   不能 `cmd &` 后吞掉退出码；成功时退出 0。
// - .githooks/pre-commit：在只含暂存区 index 内容的临时快照里运行 verify:static，
//   不读取工作区未暂存改动/未跟踪文件；暂存违规必红、未暂存违规不影响；退出清理临时目录。
// 依赖仅 Node、系统 make/sleep 与 git；mvn/java/npm 全部用 stub 替代，不启动真实服务。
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
let skipped = 0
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

function testIf(condition, name, fn) {
  if (!condition) {
    skipped += 1
    return
  }
  test(name, fn)
}

function assert(condition, message) {
  if (!condition) throw new Error(message)
}

// ---------------------------------------------------------------------------
// Makefile dev（CI 的 Playwright 容器没有 make 时跳过；本地开发机/其它镜像照常验证）
// ---------------------------------------------------------------------------

const makeProbe = spawnSync('make', ['--version'], { encoding: 'utf8' })
const makeAvailable = !makeProbe.error && makeProbe.status === 0

testIf(makeAvailable, 'Makefile dev · 子进程都成功时退出 0', (sandbox) => {
  const res = runMakeDev(sandbox)
  assert(res.error?.code !== 'ETIMEDOUT', 'dev 正常退出不应超时')
  assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stdout}\n${res.stderr}`)
  assert(res.log.includes('mvn -B'), `应启动后端构建：${res.log}`)
  assert(res.log.includes('java -jar'), `应启动后端服务：${res.log}`)
  assert(res.log.includes('npm --prefix web run dev'), `应启动前端 dev：${res.log}`)
})

testIf(makeAvailable, 'Makefile dev · 后端失败时尽快失败并收掉前端', (sandbox) => {
  const res = runMakeDev(sandbox, { MVN_EXIT: '3', NPM_SLEEP: '30' }, 6000)
  assert(res.error?.code !== 'ETIMEDOUT', '后端失败后 make 不应等待 30 秒的前端子进程')
  assert(
    res.status !== null && res.status !== 0,
    `子进程失败应让 make 非零退出，实际 ${res.status}`,
  )
  assert(waitDead(join(sandbox.pidsDir, 'npm.pid')), '后端失败后应终止仍在运行的前端子进程')
})

testIf(makeAvailable, 'Makefile dev · 前端失败时尽快失败并收掉后端', (sandbox) => {
  const res = runMakeDev(sandbox, { NPM_EXIT: '7', JAVA_SLEEP: '30' }, 6000)
  assert(res.error?.code !== 'ETIMEDOUT', '前端失败后 make 不应等待 30 秒的后端子进程')
  assert(
    res.status !== null && res.status !== 0,
    `子进程失败应让 make 非零退出，实际 ${res.status}`,
  )
  assert(waitDead(join(sandbox.pidsDir, 'java.pid')), '前端失败后应终止仍在运行的后端子进程')
})

// ---------------------------------------------------------------------------
// .githooks/pre-commit
// ---------------------------------------------------------------------------

const cleanGitEnv = { ...process.env }
delete cleanGitEnv.GIT_DIR
delete cleanGitEnv.GIT_INDEX_FILE
delete cleanGitEnv.GIT_WORK_TREE
cleanGitEnv.GIT_CONFIG_GLOBAL = '/dev/null'
cleanGitEnv.GIT_CONFIG_SYSTEM = '/dev/null'
cleanGitEnv.GIT_TERMINAL_PROMPT = '0'

function git(cwd, args) {
  const result = spawnSync('git', args, { cwd, env: cleanGitEnv, encoding: 'utf8' })
  if (result.status !== 0) {
    throw new Error(`git ${args.join(' ')} 失败：${result.stderr || result.stdout}`)
  }
  return result.stdout ?? ''
}

function createHookSandbox() {
  const root = mkdtempSync(join(tmpdir(), 'precommit-selftest-'))
  const hookBin = join(root, 'hook-bin')
  const tmpDir = join(root, 'tmp')
  const logFile = join(root, 'hook-npm.log')
  mkdirSync(hookBin, { recursive: true })
  mkdirSync(tmpDir, { recursive: true })
  mkdirSync(join(root, 'web/node_modules'), { recursive: true })
  mkdirSync(join(root, 'node_modules'), { recursive: true })
  mkdirSync(join(root, 'scripts'), { recursive: true })
  mkdirSync(join(root, '.githooks'), { recursive: true })
  copyFileSync(join(repoRoot, '.githooks/pre-commit'), join(root, '.githooks/pre-commit'))
  chmodSync(join(root, '.githooks/pre-commit'), 0o755)
  copyFileSync(
    join(repoRoot, 'scripts/self-test-checks.mjs'),
    join(root, 'scripts/self-test-checks.mjs'),
  )
  writeFile(join(root, 'scripts/foo.txt'), 'v1\n')
  writeFile(join(root, 'gone.txt'), 'bye\n')
  writeFile(join(root, 'web/package.json'), '{}\n')

  git(root, ['init', '-q'])
  git(root, ['config', 'user.email', 'precommit-selftest@example.invalid'])
  git(root, ['config', 'user.name', 'precommit selftest'])
  git(root, ['add', '-A'])
  git(root, ['commit', '-qm', 'init'])

  writeExecutable(
    join(hookBin, 'npm'),
    `#!/usr/bin/env bash
set -u
prefix=""
prev=""
for arg in "$@"; do
  if [ "$prev" = "--prefix" ]; then prefix="$arg"; fi
  prev="$arg"
done
log="\${HOOK_TEST_LOG:?}"
{
  printf 'PREFIX=%s\\n' "$prefix"
  printf 'FOO_BEGIN\\n'
  cat "$prefix/../scripts/foo.txt" 2>/dev/null || printf 'MISSING'
  printf '\\nFOO_END\\n'
  printf 'GONE_BEGIN\\n'
  cat "$prefix/../gone.txt" 2>/dev/null || printf 'MISSING'
  printf '\\nGONE_END\\n'
  printf 'NEW_BEGIN\\n'
  cat "$prefix/../added.txt" 2>/dev/null || printf 'MISSING'
  printf '\\nNEW_END\\n'
  if [ -d "$prefix/node_modules" ]; then printf 'NODE_MODULES=present\\n'; else printf 'NODE_MODULES=missing\\n'; fi
  printf 'CI=%s\\n' "\${CI:-}"
  if [ -n "\${HOOK_INVOKE_SELF_TEST:-}" ]; then
    printf 'SELFTEST_BEGIN\\n'
    node "$prefix/../scripts/self-test-checks.mjs" --list-controlled-files 2>&1
    printf '\\nSELFTEST_EXIT=%s\\n' "$?"
    printf 'SELFTEST_END\\n'
  fi
} >> "$log"
if [ -n "\${HOOK_TEST_FAIL_ON:-}" ]; then
  if grep -qF -- "\${HOOK_TEST_FAIL_ON}" "$prefix/../scripts/foo.txt" 2>/dev/null; then
    exit 1
  fi
fi
exit 0
`,
  )

  return {
    root,
    tmpDir,
    logFile,
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

function runHook(sandbox, extraEnv = {}) {
  writeFile(sandbox.logFile, '')
  const env = { ...cleanGitEnv }
  for (const key of ['HOOK_TEST_FAIL_ON', 'HOOK_INVOKE_SELF_TEST']) delete env[key]
  const result = spawnSync('bash', [join(sandbox.root, '.githooks/pre-commit')], {
    cwd: sandbox.root,
    env: {
      ...env,
      PATH: `${join(sandbox.root, 'hook-bin')}:${process.env.PATH}`,
      TMPDIR: sandbox.tmpDir,
      HOOK_TEST_LOG: sandbox.logFile,
      ...extraEnv,
    },
    encoding: 'utf8',
    timeout: 15000,
  })
  return {
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    log: readFileSync(sandbox.logFile, 'utf8'),
  }
}

function section(log, name) {
  const match = new RegExp(`${name}_BEGIN\\n([\\s\\S]*?)\\n${name}_END`).exec(log)
  return match ? match[1].trim() : null
}

function testHook(name, fn) {
  const sandbox = createHookSandbox()
  try {
    fn(sandbox)
    passed += 1
  } catch (error) {
    failures.push(`✗ ${name}：${error.message}`)
  } finally {
    sandbox.cleanup()
  }
}

testHook('pre-commit · 校验暂存区内容而非工作区未暂存改动', (sandbox) => {
  writeFile(join(sandbox.root, 'scripts/foo.txt'), 'staged-v2\n')
  git(sandbox.root, ['add', 'scripts/foo.txt'])
  writeFile(join(sandbox.root, 'scripts/foo.txt'), 'worktree-dirty\n')

  writeFile(join(sandbox.root, 'added.txt'), 'new-staged\n')
  git(sandbox.root, ['add', 'added.txt'])
  writeFile(join(sandbox.root, 'added.txt'), 'new-dirty\n')

  git(sandbox.root, ['rm', '-q', '--cached', 'gone.txt'])

  const res = runHook(sandbox)
  assert(res.status === 0, `暂存内容应通过校验，实际 ${res.status}\n${res.stderr}`)
  assert(section(res.log, 'FOO') === 'staged-v2', `应校验暂存版本：\n${res.log}`)
  assert(!res.log.includes('worktree-dirty'), `不应读取工作区未暂存改动：\n${res.log}`)
  assert(section(res.log, 'GONE') === 'MISSING', `暂存删除的文件不应出现在快照：\n${res.log}`)
  assert(section(res.log, 'NEW') === 'new-staged', `暂存新增文件应出现且取暂存内容：\n${res.log}`)
  assert(res.log.includes('NODE_MODULES=present'), `临时快照应链接 web/node_modules：\n${res.log}`)
  assert(res.log.includes('CI=true'), `verify:static 应以 CI=true 运行：\n${res.log}`)
  assert(
    !res.log.includes(`PREFIX=${join(sandbox.root, 'web')}`),
    `verify:static 应在临时快照而非工作区运行：\n${res.log}`,
  )
  assert(readdirSync(sandbox.tmpDir).length === 0, 'hook 退出后应清理临时目录')
})

testHook('pre-commit · 暂存的违规即使工作区已修好也必须失败', (sandbox) => {
  writeFile(join(sandbox.root, 'scripts/foo.txt'), 'BAD-staged\n')
  git(sandbox.root, ['add', 'scripts/foo.txt'])
  writeFile(join(sandbox.root, 'scripts/foo.txt'), 'clean-worktree\n')

  const res = runHook(sandbox, { HOOK_TEST_FAIL_ON: 'BAD' })
  assert(res.status !== null && res.status !== 0, `暂存违规应失败，实际 ${res.status}`)
  assert(section(res.log, 'FOO') === 'BAD-staged', `应看到暂存违规内容：\n${res.log}`)
  assert(readdirSync(sandbox.tmpDir).length === 0, '失败退出后也应清理临时目录')
})

testHook('pre-commit · 工作区未暂存违规不影响暂存内容通过', (sandbox) => {
  writeFile(join(sandbox.root, 'scripts/foo.txt'), 'clean-staged\n')
  git(sandbox.root, ['add', 'scripts/foo.txt'])
  writeFile(join(sandbox.root, 'scripts/foo.txt'), 'BAD-dirty\n')

  const res = runHook(sandbox, { HOOK_TEST_FAIL_ON: 'BAD' })
  assert(res.status === 0, `未暂存违规不应让 hook 失败，实际 ${res.status}\n${res.stderr}`)
  assert(section(res.log, 'FOO') === 'clean-staged', `应只看到暂存内容：\n${res.log}`)
  assert(!res.log.includes('BAD-dirty'), `不应看到工作区违规：\n${res.log}`)
})

testHook('pre-commit · 快照环境运行 check:self 文件清单不依赖 .git', (sandbox) => {
  writeFile(join(sandbox.root, 'scripts/foo.txt'), 'staged-self\n')
  git(sandbox.root, ['add', 'scripts/foo.txt'])
  writeFile(join(sandbox.root, 'added.txt'), 'new-staged\n')
  git(sandbox.root, ['add', 'added.txt'])
  git(sandbox.root, ['rm', '-q', '--cached', 'gone.txt'])

  const res = runHook(sandbox, { HOOK_INVOKE_SELF_TEST: '1' })
  assert(
    res.status === 0,
    `快照内运行 check:self 文件清单不应失败，实际 ${res.status}\n${res.stderr}`,
  )
  assert(res.log.includes('SELFTEST_EXIT=0'), `check:self 文件清单应以 0 退出：\n${res.log}`)
  assert(!res.log.includes('not a git repository'), `不应因快照无 .git 报错：\n${res.log}`)
  const listing = /SELFTEST_BEGIN\n([\s\S]*?)\nSELFTEST_EXIT=0/.exec(res.log)?.[1] ?? ''
  const files = listing
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
  assert(files.includes('scripts/foo.txt'), `清单应包含暂存的 scripts/foo.txt：${files}`)
  assert(files.includes('scripts/self-test-checks.mjs'), `清单应包含 self-test-checks：${files}`)
  assert(files.includes('added.txt'), `清单应包含暂存新增文件：${files}`)
  assert(!files.includes('gone.txt'), `暂存删除的文件不应进入清单：${files}`)
  assert(
    !files.some((file) => file.includes('node_modules')),
    `清单不应遍历 node_modules：${files}`,
  )
  assert(
    !files.some((file) => file.endsWith('worktree-dirty') || file.endsWith('.git')),
    `清单不应泄露工作区/仓库内部文件：${files}`,
  )
})

testHook('pre-commit · 缺少 web/node_modules 时给出明确错误', (sandbox) => {
  rmSync(join(sandbox.root, 'web/node_modules'), { recursive: true, force: true })
  const res = runHook(sandbox)
  assert(res.status !== null && res.status !== 0, '缺少 node_modules 应失败')
  assert(
    res.stderr.includes('node_modules') && res.stderr.includes('npm ci'),
    `应提示安装依赖：${res.stderr}`,
  )
})

if (failures.length) {
  console.error('本地开发工具链离线自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(
  `local scripts self-test ok (${passed} cases${skipped ? `，${skipped} skipped：环境缺少 make` : ''})`,
)
