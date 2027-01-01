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
  utimesSync,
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

  // #613 T04：Make 目标委托 Nx 原生命令；sandbox 里放 nx 与 verify.sh 桩记录调用参数。
  mkdirSync(join(root, 'node_modules', '.bin'), { recursive: true })
  writeExecutable(
    join(root, 'node_modules', '.bin', 'nx'),
    `#!/usr/bin/env bash
printf 'nx %s\\n' "$*" >> "$STUB_LOG"
printf 'NX_SKIP_NX_CACHE=%s\\n' "\${NX_SKIP_NX_CACHE:-}" >> "$STUB_LOG"
exit "\${NX_STUB_EXIT:-0}"
`,
  )
  mkdirSync(join(root, 'scripts'), { recursive: true })
  copyFileSync(join(repoRoot, 'scripts/clean.mjs'), join(root, 'scripts/clean.mjs'))
  copyFileSync(join(repoRoot, 'scripts/bootstrap.mjs'), join(root, 'scripts/bootstrap.mjs'))
  copyFileSync(join(repoRoot, 'scripts/dev-server.mjs'), join(root, 'scripts/dev-server.mjs'))
  writeExecutable(
    join(root, 'scripts/verify.sh'),
    `#!/usr/bin/env bash
printf 'verify NX_SKIP_NX_CACHE=%s VERIFY_NATIVE=%s\\n' "\${NX_SKIP_NX_CACHE:-}" "\${VERIFY_NATIVE:-}" >> "$STUB_LOG"
exit "\${VERIFY_EXIT:-0}"
`,
  )
  writeExecutable(
    join(root, 'scripts/check.mjs'),
    `#!/usr/bin/env node
import { appendFileSync } from 'node:fs'
appendFileSync(process.env.STUB_LOG, 'check ' + process.argv.slice(2).join(' ') + '\\n')
process.exit(Number(process.env.CHECK_EXIT || 0))
`,
  )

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
    'NX_STUB_EXIT',
    'NX_SKIP_NX_CACHE',
    'VERIFY_EXIT',
    'VERIFY_NATIVE',
    'CHECK_EXIT',
    'DEV_SERVER_SKIP_BOOTSTRAP',
  ]) {
    delete env[key]
  }
  return {
    ...env,
    PATH: `${sandbox.binDir}:${process.env.PATH}`,
    TMPDIR: sandbox.tmpDir,
    STUB_LOG: sandbox.logFile,
    STUB_PIDS: sandbox.pidsDir,
    DEV_SERVER_SKIP_BOOTSTRAP: '1',
    ...extraEnv,
  }
}

function isAlive(pid) {
  try {
    process.kill(pid, 0)
    // Linux 容器里孤儿进程若暂未被 PID 1 回收会以 zombie 形态通过 kill(0)；/proc 状态 Z 视为已退出。
    if (process.platform === 'linux') {
      const stat = readFileSync(`/proc/${pid}/stat`, 'utf8')
      const state = stat.slice(stat.lastIndexOf(')') + 2).split(' ')[0]
      if (state === 'Z' || state === 'X') return false
    }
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

function runMake(sandbox, target, extraEnv = {}, timeout = 8000) {
  writeFile(sandbox.logFile, '')
  const result = spawnSync('make', ['-f', 'Makefile', target], {
    cwd: sandbox.root,
    env: cleanEnv(sandbox, extraEnv),
    encoding: 'utf8',
    timeout,
  })
  return {
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    log: readFileSync(sandbox.logFile, 'utf8'),
  }
}

function createVerifySandbox() {
  const root = mkdtempSync(join(tmpdir(), 'verify-selftest-'))
  const binDir = join(root, 'bin')
  const tmpDir = join(root, 'tmp')
  mkdirSync(binDir, { recursive: true })
  mkdirSync(tmpDir, { recursive: true })
  mkdirSync(join(root, 'scripts'), { recursive: true })
  mkdirSync(join(root, 'web'), { recursive: true })
  copyFileSync(join(repoRoot, 'scripts/verify.sh'), join(root, 'scripts/verify.sh'))
  chmodSync(join(root, 'scripts/verify.sh'), 0o755)
  const logFile = join(root, 'verify-stub.log')
  const pidFile = join(root, 'nx-sleep.pid')
  writeExecutable(
    join(root, 'node_modules', '.bin', 'nx'),
    `#!/usr/bin/env bash
printf 'nx %s\\n' "$*" >> "$VERIFY_STUB_LOG"
printf 'NX_SKIP_NX_CACHE=%s\\n' "\${NX_SKIP_NX_CACHE:-}" >> "$VERIFY_STUB_LOG"
if [ "\${NX_STUB_SLEEP:-0}" = "1" ]; then
  sleep 30 &
  child=$!
  printf '%s\\n' "$child" > "$NX_STUB_PID_FILE"
  trap 'kill -TERM $child 2>/dev/null || true; wait "$child" 2>/dev/null || true; exit 143' TERM INT
  wait "$child" || true
  exit 143
fi
exit "\${NX_STUB_EXIT:-0}"
`,
  )
  writeExecutable(
    join(binDir, 'npm'),
    `#!/usr/bin/env bash
printf 'npm %s\\n' "$*" >> "$VERIFY_STUB_LOG"
exit "\${NPM_EXIT:-0}"
`,
  )
  writeExecutable(
    join(binDir, 'mvn'),
    `#!/usr/bin/env bash
printf 'mvn %s\\n' "$*" >> "$VERIFY_STUB_LOG"
exit "\${MVN_EXIT:-0}"
`,
  )
  return {
    root,
    binDir,
    tmpDir,
    logFile,
    pidFile,
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

function runVerifySh(sandbox, extraEnv = {}) {
  writeFile(sandbox.logFile, '')
  const env = { ...cleanGitEnv }
  for (const key of [
    'NPM_EXIT',
    'MVN_EXIT',
    'VERIFY_NATIVE',
    'VERIFY_FAIL_FAST',
    'VERIFY_VERBOSE',
    'VERIFY_SERIAL',
    'NX_PARALLEL',
    'NX_SKIP_NX_CACHE',
    'NX_STUB_EXIT',
    'NX_STUB_SLEEP',
    'NX_STUB_PID_FILE',
  ]) {
    delete env[key]
  }
  const result = spawnSync('sh', [join(sandbox.root, 'scripts/verify.sh')], {
    cwd: sandbox.root,
    env: {
      ...env,
      PATH: `${sandbox.binDir}:${process.env.PATH}`,
      TMPDIR: sandbox.tmpDir,
      VERIFY_STUB_LOG: sandbox.logFile,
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

function createWorktreeSandbox(withDeps) {
  const root = mkdtempSync(join(tmpdir(), 'worktree-selftest-'))
  const repo = join(root, 'main')
  const wt = join(root, 'wt1')
  const binDir = join(root, 'bin')
  mkdirSync(join(repo, 'scripts'), { recursive: true })
  mkdirSync(binDir, { recursive: true })
  copyFileSync(join(repoRoot, 'scripts/worktree-add.sh'), join(repo, 'scripts/worktree-add.sh'))
  chmodSync(join(repo, 'scripts/worktree-add.sh'), 0o755)
  writeFile(join(repo, 'README.md'), 'worktree selftest\n')
  writeFile(join(repo, '.gitignore'), 'node_modules\n')
  if (withDeps) {
    writeFile(join(repo, 'web/node_modules/marker.txt'), 'web-deps\n')
    writeFile(join(repo, 'node_modules/marker.txt'), 'root-deps\n')
  }
  git(repo, ['init', '-q'])
  git(repo, ['config', 'user.email', 'worktree-selftest@example.invalid'])
  git(repo, ['config', 'user.name', 'worktree selftest'])
  git(repo, ['add', '-A'])
  git(repo, ['commit', '-qm', 'init'])
  const logFile = join(root, 'npm-stub.log')
  writeExecutable(
    join(binDir, 'npm'),
    `#!/usr/bin/env bash
printf 'npm %s\\n' "$*" >> "$WT_STUB_LOG"
prefix=""
prev=""
for arg in "$@"; do
  if [ "$prev" = "--prefix" ]; then prefix="$arg"; fi
  prev="$arg"
done
if [ -n "$prefix" ]; then mkdir -p "$prefix/node_modules"; printf 'installed\\n' > "$prefix/node_modules/.installed"; fi
exit 0
`,
  )
  writeFile(logFile, '')
  const env = { ...cleanGitEnv }
  delete env.GIT_CONFIG_GLOBAL
  env.GIT_CONFIG_GLOBAL = '/dev/null'
  const result = spawnSync('bash', [join(repo, 'scripts/worktree-add.sh'), 'feat/wt', wt, 'HEAD'], {
    cwd: repo,
    env: {
      ...env,
      PATH: `${binDir}:${process.env.PATH}`,
      WT_STUB_LOG: logFile,
    },
    encoding: 'utf8',
    timeout: 20000,
  })
  return {
    root,
    repo,
    wt,
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    log: readFileSync(logFile, 'utf8'),
    cleanup() {
      spawnSync('git', ['worktree', 'remove', '--force', wt], {
        cwd: repo,
        env: cleanGitEnv,
        encoding: 'utf8',
      })
      rmSync(root, { recursive: true, force: true })
    },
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

// ---------------------------------------------------------------------------
// Makefile 统一入口（#613 T04）
// ---------------------------------------------------------------------------

testIf(makeAvailable, 'dev-server · 无 jar 时增量构建后启动，失败退出码传播', (sandbox) => {
  const res = runMake(sandbox, 'dev-server')
  assert(res.status === 0, `make dev-server 应成功：${res.stderr}`)
  assert(
    res.log.includes('mvn -B -q -DskipTests -pl lingshu-oa-server -am package'),
    `无 jar 时应增量构建（不是 install）：${res.log}`,
  )
  assert(
    res.log.includes('java -jar lingshu-oa-server/target/lingshu-oa-server.jar'),
    `应启动 dev profile jar：${res.log}`,
  )
  assert(!res.log.includes(' install'), `dev-server 不应每轮 mvn install：${res.log}`)
  const failed = runMake(sandbox, 'dev-server', { MVN_EXIT: '4' })
  assert(failed.status !== null && failed.status !== 0, `构建失败应非零退出，实际 ${failed.status}`)
})

testIf(makeAvailable, 'dev-server · jar 比源码新时跳过 Maven 构建', (sandbox) => {
  const jar = join(sandbox.root, 'server/lingshu-oa-server/target/lingshu-oa-server.jar')
  const source = join(sandbox.root, 'server/lingshu-oa-common/src/main/java/Result.java')
  writeFile(jar, 'jar\n')
  writeFile(source, 'class Result {}\n')
  const future = new Date(Date.now() + 60_000)
  utimesSync(jar, future, future)
  const res = runMake(sandbox, 'dev-server')
  assert(res.status === 0, `已最新 jar 的 dev-server 应成功：${res.stderr}`)
  assert(res.log.includes('java -jar'), `应直接启动 jar：${res.log}`)
  assert(!res.log.includes('mvn -B'), `jar 最新时不应进入 Maven：${res.log}`)
})

testIf(makeAvailable, 'Makefile · build/test/smoke 委托 Nx 原生命令', (sandbox) => {
  const build = runMake(sandbox, 'build')
  assert(build.status === 0, `make build 应成功：${build.stderr}`)
  assert(
    build.log.includes('nx run-many -t build -p web,server --parallel=3'),
    `build 应调用 nx run-many：${build.log}`,
  )
  const testResult = runMake(sandbox, 'test')
  assert(testResult.status === 0, `make test 应成功：${testResult.stderr}`)
  assert(
    testResult.log.includes('nx run web:test-unit'),
    `test 应调用 web:test-unit：${testResult.log}`,
  )
  assert(
    testResult.log.includes('nx run server:test'),
    `test 应调用 server:test：${testResult.log}`,
  )
  const smoke = runMake(sandbox, 'smoke')
  assert(smoke.status === 0, `make smoke 应成功：${smoke.stderr}`)
  assert(smoke.log.includes('nx run web:smoke'), `smoke 应调用 web:smoke：${smoke.log}`)
})

testIf(
  makeAvailable,
  'Makefile · check 走影响范围判定、verify 全量、verify-fresh 绕过缓存',
  (sandbox) => {
    const check = runMake(sandbox, 'check')
    assert(check.status === 0, `make check 应成功：${check.stderr}`)
    assert(check.log.includes('check '), `check 应委托 scripts/check.mjs：${check.log}`)
    const checkFailed = runMake(sandbox, 'check', { CHECK_EXIT: '4' })
    assert(
      checkFailed.status !== null && checkFailed.status !== 0,
      `check 失败应让 make 非零退出，实际 ${checkFailed.status}`,
    )
    const verify = runMake(sandbox, 'verify')
    assert(
      verify.status === 0 && verify.log.includes('verify NX_SKIP_NX_CACHE= VERIFY_NATIVE='),
      `verify 应走全量门禁：${verify.log}`,
    )
    const fresh = runMake(sandbox, 'verify-fresh')
    assert(fresh.status === 0, `make verify-fresh 应成功：${fresh.stderr}`)
    assert(
      fresh.log.includes('verify NX_SKIP_NX_CACHE=true'),
      `verify-fresh 应绕过 Nx 缓存：${fresh.log}`,
    )
  },
)

testIf(makeAvailable, 'Makefile · release-build 强制重建且不发布', (sandbox) => {
  const res = runMake(sandbox, 'release-build')
  assert(res.status === 0, `make release-build 应成功：${res.stderr}`)
  assert(
    res.log.includes('nx run-many -t build -p web,server --parallel=3'),
    `应构建 jar 与 dist：${res.log}`,
  )
  assert(res.log.includes('NX_SKIP_NX_CACHE=true'), `发布构建应跳过任务缓存：${res.log}`)
  assert(!/docker|gh release|publish|push/i.test(res.log), `release-build 不应发布：${res.log}`)
})

testIf(makeAvailable, 'Makefile · Nx 任务失败让 make 非零退出', (sandbox) => {
  const res = runMake(sandbox, 'build', { NX_STUB_EXIT: '5' })
  assert(res.status !== null && res.status !== 0, `nx 失败应让 make 非零退出，实际 ${res.status}`)
})

testIf(makeAvailable, 'Makefile · clean 只清项目产物，保留依赖与 Nx 缓存', (sandbox) => {
  writeFile(join(sandbox.root, 'web/dist/index.html'), 'x\n')
  writeFile(join(sandbox.root, 'server/lingshu-oa-common/target/a.class'), 'x\n')
  writeFile(join(sandbox.root, 'web/coverage/x.json'), '{}\n')
  writeFile(join(sandbox.root, 'web/node_modules/pkg/index.js'), 'x\n')
  writeFile(join(sandbox.root, 'node_modules/nx/index.js'), 'x\n')
  writeFile(join(sandbox.root, '.nx/cache/entry'), 'x\n')
  writeFile(join(sandbox.root, 'perf/results/out.json'), '{}\n')
  const res = runMake(sandbox, 'clean')
  assert(res.status === 0, `make clean 应成功：${res.stderr}`)
  assert(!existsSync(join(sandbox.root, 'web/dist')), 'web/dist 应被清理')
  assert(
    !existsSync(join(sandbox.root, 'server/lingshu-oa-common/target')),
    'server target 应被清理',
  )
  assert(!existsSync(join(sandbox.root, 'perf/results')), 'perf/results 应被清理')
  assert(existsSync(join(sandbox.root, 'web/node_modules/pkg/index.js')), 'web 依赖不应被清理')
  assert(existsSync(join(sandbox.root, 'node_modules/nx/index.js')), '根依赖不应被清理')
  assert(existsSync(join(sandbox.root, '.nx/cache/entry')), 'Nx 缓存不应被 clean 清理')
})

testHook('pre-commit · 缺少根 node_modules 时给出明确错误', (sandbox) => {
  rmSync(join(sandbox.root, 'node_modules'), { recursive: true, force: true })
  const res = runHook(sandbox)
  assert(res.status !== null && res.status !== 0, '缺少根 node_modules 应失败')
  assert(
    res.stderr.includes('node_modules') && res.stderr.includes('npm ci'),
    `应提示安装根依赖：${res.stderr}`,
  )
})

{
  const vs = createVerifySandbox()
  try {
    test('verify.sh · 原生命令回退与失败退出码', () => {
      const ok = runVerifySh(vs, { VERIFY_NATIVE: '1' })
      assert(ok.status === 0, `原生 verify 应成功：${ok.stderr}`)
      assert(ok.log.includes('npm --prefix'), `应调用 npm verify：${ok.log}`)
      assert(ok.log.includes('run verify'), `应调用前端 verify：${ok.log}`)
      assert(
        ok.log.includes('mvn -B -pl lingshu-oa-server -am test'),
        `应调用服务端测试：${ok.log}`,
      )
      const npmFail = runVerifySh(vs, { VERIFY_NATIVE: '1', NPM_EXIT: '5' })
      assert(npmFail.status === 5, `前端失败应传播退出码 5，实际 ${npmFail.status}`)
      const mvnFail = runVerifySh(vs, { VERIFY_NATIVE: '1', MVN_EXIT: '7' })
      assert(mvnFail.status === 7, `服务端失败应传播退出码 7，实际 ${mvnFail.status}`)
    })

    test('verify.sh · 默认由 Nx 并行调度并可调并发/快速失败/详细输出', () => {
      const beforeTmp = readdirSync(vs.tmpDir).sort()
      const ok = runVerifySh(vs)
      assert(ok.status === 0, `默认 verify 应成功：${ok.stderr}`)
      assert(
        ok.log.includes('nx run-many -t verify -p web,server --parallel=3 --output-style=summary'),
        `默认应并行调度 web:verify 与 server:verify：${ok.log}`,
      )
      assert(!ok.log.includes('npm --prefix'), '默认路径不应直接调用原生串行命令')
      const tuned = runVerifySh(vs, {
        NX_PARALLEL: '5',
        VERIFY_FAIL_FAST: '1',
        VERIFY_VERBOSE: '1',
      })
      assert(tuned.status === 0, `调参 verify 应成功：${tuned.stderr}`)
      assert(tuned.log.includes('--parallel=5'), `NX_PARALLEL 应调整并发上限：${tuned.log}`)
      assert(tuned.log.includes('--nxBail'), `VERIFY_FAIL_FAST 应启用快速失败：${tuned.log}`)
      assert(
        tuned.log.includes('--output-style=static'),
        `VERIFY_VERBOSE 应输出完整日志：${tuned.log}`,
      )
      const serial = runVerifySh(vs, { VERIFY_SERIAL: '1' })
      assert(serial.log.includes('--parallel=1'), `VERIFY_SERIAL 应串行回退：${serial.log}`)
      const fresh = runVerifySh(vs, { NX_SKIP_NX_CACHE: 'true' })
      assert(
        fresh.log.includes('NX_SKIP_NX_CACHE=true'),
        `verify-fresh 应透传跳过缓存：${fresh.log}`,
      )
      const failed = runVerifySh(vs, { NX_STUB_EXIT: '9' })
      assert(failed.status === 9, `Nx 失败应传播退出码 9，实际 ${failed.status}`)
      assert(
        JSON.stringify(readdirSync(vs.tmpDir).sort()) === JSON.stringify(beforeTmp),
        'verify 退出后应清理临时日志',
      )
    })

    test('verify.sh · Ctrl+C 终止子进程组并清理临时资源', () => {
      writeFile(vs.logFile, '')
      const beforeTmp = readdirSync(vs.tmpDir).sort()
      const env = { ...cleanGitEnv }
      for (const key of ['VERIFY_NATIVE', 'NX_STUB_EXIT', 'NX_STUB_SLEEP', 'NX_STUB_PID_FILE']) {
        delete env[key]
      }
      const helperScript = join(vs.root, 'interrupt-helper.cjs')
      writeFile(
        helperScript,
        `const { spawn } = require('node:child_process')
const { existsSync } = require('node:fs')
const child = spawn('sh', [${JSON.stringify(join(vs.root, 'scripts/verify.sh'))}], {
  cwd: ${JSON.stringify(vs.root)},
  stdio: ['ignore', 'pipe', 'pipe'],
})
const pidFile = ${JSON.stringify(vs.pidFile)}
const started = Date.now()
const timer = setInterval(() => {
  // 等 Nx stub 真正启动（写入 pid 文件）后再发 SIGINT，避免在 verify.sh 尚未记下 nx_pid 时抢先中断留下孤儿进程。
  if (existsSync(pidFile) || Date.now() - started > 5000) {
    clearInterval(timer)
    setTimeout(() => child.kill('SIGINT'), 200)
  }
}, 50)
child.on('exit', (code, signal) => {
  clearInterval(timer)
  console.log(JSON.stringify({ code, signal }))
})
`,
      )
      const result = spawnSync(process.execPath, [helperScript], {
        cwd: vs.root,
        encoding: 'utf8',
        timeout: 15000,
        env: {
          ...env,
          PATH: `${vs.binDir}:${process.env.PATH}`,
          TMPDIR: vs.tmpDir,
          VERIFY_STUB_LOG: vs.logFile,
          NX_STUB_SLEEP: '1',
          NX_STUB_PID_FILE: vs.pidFile,
        },
      })
      assert(result.status === 0, `中断辅助脚本应成功：${result.stderr}`)
      const outcome = JSON.parse(result.stdout.trim().split('\n').at(-1))
      assert(outcome.code === 130, `Ctrl+C 应以 130 退出：${result.stdout}`)
      assert(waitDead(vs.pidFile), '验证脚本退出后 Nx 子进程组应被终止')
      assert(
        JSON.stringify(readdirSync(vs.tmpDir).sort()) === JSON.stringify(beforeTmp),
        '中断后应清理临时日志',
      )
    })
  } finally {
    vs.cleanup()
  }
}

{
  const ws = createWorktreeSandbox(true)
  try {
    test('worktree-add · 新建 worktree 准备根与 web 依赖', () => {
      assert(ws.status === 0, `worktree-add 应成功：${ws.stdout}\n${ws.stderr}`)
      if (process.platform === 'darwin') {
        assert(existsSync(join(ws.wt, 'web/node_modules/marker.txt')), '应复制 web/node_modules')
        assert(existsSync(join(ws.wt, 'node_modules/marker.txt')), '应复制根 node_modules')
        assert(ws.log.trim() === '', `主检出已有依赖时不应重装：${ws.log}`)
      } else {
        assert(
          ws.log.includes(`npm --prefix ${ws.wt}/web ci --prefer-offline`),
          `Linux 应走离线 npm ci（web）：${ws.log}`,
        )
        assert(
          ws.log.includes(`npm --prefix ${ws.wt} ci --prefer-offline`),
          `Linux 应走离线 npm ci（根）：${ws.log}`,
        )
        assert(existsSync(join(ws.wt, 'web/node_modules/.installed')), 'web 依赖应由 npm ci 安装')
        assert(existsSync(join(ws.wt, 'node_modules/.installed')), '根依赖应由 npm ci 安装')
      }
    })
  } finally {
    ws.cleanup()
  }
}

{
  const ws = createWorktreeSandbox(false)
  try {
    test('worktree-add · 主检出缺依赖时回退 npm ci --prefer-offline', () => {
      assert(ws.status === 0, `worktree-add 应成功：${ws.stdout}\n${ws.stderr}`)
      assert(
        ws.log.includes(`npm --prefix ${ws.wt}/web ci --prefer-offline`),
        `web 应走 npm ci：${ws.log}`,
      )
      assert(
        ws.log.includes(`npm --prefix ${ws.wt} ci --prefer-offline`),
        `根应走 npm ci：${ws.log}`,
      )
      assert(existsSync(join(ws.wt, 'web/node_modules/.installed')), 'web 依赖应由 npm ci 安装')
      assert(existsSync(join(ws.wt, 'node_modules/.installed')), '根依赖应由 npm ci 安装')
    })
  } finally {
    ws.cleanup()
  }
}

if (failures.length) {
  console.error('本地开发工具链离线自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(
  `local scripts self-test ok (${passed} cases${skipped ? `，${skipped} skipped：环境缺少 make` : ''})`,
)
