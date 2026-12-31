#!/usr/bin/env node
// bootstrap 离线自测（#613 T07）：在沙箱里验证首次补齐、未变化跳过、锁文件变化重装、
// POM 变化重装、--check 只检查、--force 强制、浏览器检测与安装失败传播。
import { spawnSync } from 'node:child_process'
import {
  chmodSync,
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
const bootstrapScript = join(repoRoot, 'scripts', 'bootstrap.mjs')

let passed = 0
const failures = []

function test(name, fn) {
  try {
    fn()
    passed += 1
  } catch (error) {
    failures.push(`✗ ${name}：${error.message}`)
  }
}

function assert(condition, message) {
  if (!condition) throw new Error(message)
}

function writeExecutable(path, content) {
  mkdirSync(dirname(path), { recursive: true })
  writeFileSync(path, content, 'utf8')
  chmodSync(path, 0o755)
}

function writeFile(path, content) {
  mkdirSync(dirname(path), { recursive: true })
  writeFileSync(path, content, 'utf8')
}

const nodeVersion = process.versions.node
const engine = `^${nodeVersion}`

function createSandbox() {
  const root = mkdtempSync(join(tmpdir(), 'bootstrap-selftest-'))
  const binDir = join(root, 'stub-bin')
  const logFile = join(root, 'stub.log')
  const browsersPath = join(root, 'browsers')
  writeFile(join(root, '.nvmrc'), `${nodeVersion}\n`)
  writeFile(
    join(root, 'package.json'),
    `${JSON.stringify({ name: 'sb', engines: { node: engine } })}\n`,
  )
  writeFile(join(root, 'package-lock.json'), '{"lockfileVersion":3,"packages":{}}\n')
  writeFile(
    join(root, 'web/package.json'),
    `${JSON.stringify({ name: 'sb-web', engines: { node: engine } })}\n`,
  )
  writeFile(join(root, 'web/package-lock.json'), '{"lockfileVersion":3,"packages":{}}\n')
  writeFile(
    join(root, 'server/pom.xml'),
    '<project><properties><java.version>21</java.version></properties><modules><module>lingshu-oa-common</module></modules></project>\n',
  )
  writeFile(join(root, 'server/lingshu-oa-common/pom.xml'), '<project></project>\n')
  writeFile(
    join(root, 'server/lingshu-oa-server/src/main/resources/application-dev.yml'),
    'server: {}\n',
  )

  writeExecutable(
    join(binDir, 'npm'),
    `#!/usr/bin/env bash
printf 'npm %s\\n' "$*" >> "$STUB_LOG"
prefix="$PWD"
prev=""
for arg in "$@"; do
  if [ "$prev" = "--prefix" ]; then prefix="$(cd "$arg" 2>/dev/null && pwd || printf '%s/%s' "$PWD" "$arg")"; fi
  prev="$arg"
done
mkdir -p "$prefix/node_modules/.bin"
printf '#!/bin/sh\\n' > "$prefix/node_modules/.bin/nx"
printf '#!/bin/sh\\n' > "$prefix/node_modules/.bin/vite"
exit "\${NPM_EXIT:-0}"
`,
  )
  writeExecutable(
    join(binDir, 'mvn'),
    `#!/usr/bin/env bash
printf 'mvn %s\\n' "$*" >> "$STUB_LOG"
if [ "\${1:-}" = "-v" ]; then
  printf 'Apache Maven 3.9.9\\n'
  exit 0
fi
exit "\${MVN_EXIT:-0}"
`,
  )
  writeExecutable(
    join(binDir, 'java'),
    `#!/usr/bin/env bash
if [ "\${1:-}" = "-version" ]; then
  printf 'openjdk version "21.0.12" 2026-07-21\\n' >&2
  exit 0
fi
exit 0
`,
  )
  writeExecutable(
    join(root, 'web/node_modules/.bin/playwright'),
    `#!/usr/bin/env bash
printf 'playwright %s\\n' "$*" >> "$STUB_LOG"
mkdir -p "$PLAYWRIGHT_BROWSERS_PATH/chromium-999"
exit "\${PW_EXIT:-0}"
`,
  )
  return {
    root,
    binDir,
    logFile,
    browsersPath,
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

function runBootstrap(sandbox, args = [], extraEnv = {}) {
  writeFile(sandbox.logFile, '')
  const env = { ...process.env }
  for (const key of ['NPM_EXIT', 'MVN_EXIT', 'PW_EXIT', 'PLAYWRIGHT_BROWSERS_PATH']) delete env[key]
  const result = spawnSync(
    process.execPath,
    [bootstrapScript, '--root', sandbox.root, '--json', ...args],
    {
      cwd: repoRoot,
      encoding: 'utf8',
      timeout: 30000,
      env: {
        ...env,
        PATH: `${sandbox.binDir}:${process.env.PATH}`,
        STUB_LOG: sandbox.logFile,
        PLAYWRIGHT_BROWSERS_PATH: sandbox.browsersPath,
        ...extraEnv,
      },
    },
  )
  const log = existsSync(sandbox.logFile) ? readFileSync(sandbox.logFile, 'utf8') : ''
  return {
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    log,
    payload: parseJson(result.stdout),
  }
}

function parseJson(text) {
  try {
    return JSON.parse(text)
  } catch {
    return null
  }
}

function statusOf(payload, name) {
  return payload?.steps?.find((step) => step.name === name)?.status
}

const sandbox = createSandbox()
try {
  test('--check 只检查：缺失项标记 needed 且不执行安装', () => {
    const res = runBootstrap(sandbox, ['--check'])
    assert(res.status !== 0, `有缺失时 --check 应非零退出，实际 ${res.status}`)
    assert(res.payload?.ok === false, '应输出 ok=false')
    for (const name of ['root-deps', 'web-deps', 'maven', 'browsers']) {
      assert(
        statusOf(res.payload, name) === 'needed',
        `${name} 应标记 needed：${JSON.stringify(res.payload?.steps)}`,
      )
    }
    assert(res.log.trim() === '', `--check 不应执行安装命令：${res.log}`)
  })

  test('首次补齐：npm ci x2、mvn install、playwright install chromium', () => {
    const res = runBootstrap(sandbox)
    assert(res.status === 0, `首次 bootstrap 应成功：${res.stderr}\n${res.stdout}`)
    assert(res.log.includes('npm ci --no-audit --no-fund'), `根应执行 npm ci：${res.log}`)
    assert(
      res.log.includes('npm --prefix web ci --no-audit --no-fund'),
      `web 应执行 npm ci：${res.log}`,
    )
    assert(res.log.includes('mvn -B -ntp -DskipTests install'), `应执行 maven install：${res.log}`)
    assert(res.log.includes('playwright install chromium'), `应安装 chromium：${res.log}`)
    assert(statusOf(res.payload, 'node') === 'ok', 'node 版本应为 ok')
  })

  test('未变化重复运行：全部跳过，不调用 npm/mvn/playwright', () => {
    const res = runBootstrap(sandbox)
    assert(res.status === 0, `重复 bootstrap 应成功：${res.stderr}`)
    assert(res.log.trim() === '', `未变化时不应执行安装命令：${res.log}`)
    for (const name of ['root-deps', 'web-deps', 'maven']) {
      assert(
        statusOf(res.payload, name) === 'skipped',
        `${name} 应 skipped：${statusOf(res.payload, name)}`,
      )
    }
    assert(
      statusOf(res.payload, 'browsers') === 'ok',
      `浏览器已存在应为 ok：${statusOf(res.payload, 'browsers')}`,
    )
  })

  test('web 锁文件变化：只重装 web 依赖', () => {
    writeFile(
      join(sandbox.root, 'web/package-lock.json'),
      '{"lockfileVersion":3,"packages":{},"x":1}\n',
    )
    const res = runBootstrap(sandbox)
    assert(res.status === 0, `锁文件变化后 bootstrap 应成功：${res.stderr}`)
    assert(res.log.includes('npm --prefix web ci'), `应重装 web 依赖：${res.log}`)
    assert(!res.log.includes('mvn -B'), `Maven 不应重装：${res.log}`)
    assert(!res.log.includes('playwright'), `浏览器不应重装：${res.log}`)
  })

  test('POM 变化：只重装 Maven', () => {
    writeFile(join(sandbox.root, 'server/lingshu-oa-common/pom.xml'), '<project><x/></project>\n')
    const res = runBootstrap(sandbox)
    assert(res.status === 0, `POM 变化后 bootstrap 应成功：${res.stderr}`)
    assert(res.log.includes('mvn -B -ntp -DskipTests install'), `应重装 Maven：${res.log}`)
    assert(!res.log.includes('npm ci'), `npm 不应重装：${res.log}`)
  })

  test('--force 强制重装全部依赖', () => {
    const res = runBootstrap(sandbox, ['--force'])
    assert(res.status === 0, `--force bootstrap 应成功：${res.stderr}`)
    assert(res.log.includes('npm ci --no-audit --no-fund'), `--force 应重装根依赖：${res.log}`)
    assert(res.log.includes('npm --prefix web ci'), `--force 应重装 web 依赖：${res.log}`)
    assert(res.log.includes('mvn -B -ntp -DskipTests install'), `--force 应重装 Maven：${res.log}`)
  })

  test('--skip-browsers 跳过浏览器检查', () => {
    rmSync(sandbox.browsersPath, { recursive: true, force: true })
    const res = runBootstrap(sandbox, ['--skip-browsers'])
    assert(res.status === 0, `--skip-browsers 应成功：${res.stderr}`)
    assert(statusOf(res.payload, 'browsers') === 'skipped', '浏览器应 skipped')
    assert(!res.log.includes('playwright'), `不应安装浏览器：${res.log}`)
  })

  test('浏览器缺失且安装失败：非零退出并说明原因', () => {
    const res = runBootstrap(sandbox, [], { PW_EXIT: '9' })
    assert(res.status !== 0, `浏览器安装失败应非零退出，实际 ${res.status}`)
    assert(statusOf(res.payload, 'browsers') === 'failed', 'browsers 应标记 failed')
  })

  test('Maven 安装失败：非零退出并说明原因', () => {
    writeFile(join(sandbox.root, 'server/lingshu-oa-common/pom.xml'), '<project><y/></project>\n')
    const res = runBootstrap(sandbox, [], { MVN_EXIT: '3' })
    assert(res.status !== 0, `mvn 失败应非零退出，实际 ${res.status}`)
    assert(statusOf(res.payload, 'maven') === 'failed', 'maven 应标记 failed')
  })
} finally {
  sandbox.cleanup()
}

if (failures.length > 0) {
  console.error('bootstrap 自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`bootstrap self-test ok (${passed} cases)`)
