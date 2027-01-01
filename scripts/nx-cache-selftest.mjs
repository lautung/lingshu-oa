#!/usr/bin/env node
// Nx 缓存白名单自测（#613 T05）：
// 在临时工作区（复制真实 nx.json，用真实 namedInputs/targetDefaults）里验证：
// 相同输入命中；源码/配置/锁文件/工具版本/根锁变化失效；无关变更不失效；失败不复用；
// 删除产物可恢复；强制重跑等价；真实项目的缓存白名单与默认关闭边界。
import { spawnSync } from 'node:child_process'
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const nxBin = join(repoRoot, 'node_modules', '.bin', 'nx')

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

if (!existsSync(nxBin)) {
  console.log('nx cache self-test skipped：缺少根 node_modules（先 npm ci）')
  process.exit(0)
}

function runNx(args, { cwd = repoRoot, env = {} } = {}) {
  const clean = { ...process.env }
  delete clean.NX_SKIP_NX_CACHE
  delete clean.NX_SELFTEST_EXIT
  const result = spawnSync(nxBin, args, {
    cwd,
    encoding: 'utf8',
    timeout: 120000,
    env: {
      ...clean,
      NX_DAEMON: 'false',
      NX_TUI: 'false',
      ...env,
    },
  })
  const stdout = `${result.stdout ?? ''}${result.stderr ?? ''}`
  return { status: result.status, stdout, hit: isCacheHit(stdout) }
}

function isCacheHit(stdout) {
  return (
    /Nx read the output from the cache instead of running the command/i.test(stdout) ||
    /existing outputs match the cache/i.test(stdout) ||
    /Cache:\s*1\/1 hit/i.test(stdout)
  )
}

function lockJson(name) {
  return JSON.stringify({
    name,
    version: '0.0.0',
    lockfileVersion: 3,
    requires: true,
    packages: { '': { name, version: '0.0.0' } },
  })
}

function createWorkspace() {
  const dir = mkdtempSync(join(tmpdir(), 'nx-cache-selftest-'))
  copyFileSync(join(repoRoot, 'nx.json'), join(dir, 'nx.json'))
  copyFileSync(join(repoRoot, '.nvmrc'), join(dir, '.nvmrc'))
  writeFileSync(
    join(dir, 'package.json'),
    JSON.stringify({ name: 'cache-selftest', version: '0.0.0', private: true }),
  )
  writeFileSync(join(dir, 'package-lock.json'), lockJson('cache-selftest'))
  mkdirSync(join(dir, 'web', 'src'), { recursive: true })
  writeFileSync(join(dir, 'web/src/input.txt'), 'v1\n')
  writeFileSync(join(dir, 'web/package.json'), JSON.stringify({ name: 'web', version: '0.0.0' }))
  writeFileSync(join(dir, 'web/package-lock.json'), lockJson('web'))
  writeFileSync(join(dir, 'web/vite.config.js'), 'export default {}\n')
  mkdirSync(join(dir, 'docs'), { recursive: true })
  writeFileSync(join(dir, 'docs/unrelated.md'), '# unrelated\n')
  const project = {
    name: 'web',
    targets: {
      probe: {
        executor: 'nx:run-commands',
        cache: true,
        inputs: ['webSource'],
        outputs: [],
        options: {
          command:
            "node -e \"console.log('probe-out:'+require('fs').readFileSync('src/input.txt','utf8').trim())\"",
          cwd: 'web',
        },
      },
      'probe-output': {
        executor: 'nx:run-commands',
        cache: true,
        inputs: ['webSource'],
        outputs: ['{projectRoot}/out.txt'],
        options: {
          command:
            "node -e \"require('fs').writeFileSync('out.txt', require('fs').readFileSync('src/input.txt'))\"",
          cwd: 'web',
        },
      },
      'probe-fail': {
        executor: 'nx:run-commands',
        cache: true,
        inputs: ['webSource'],
        outputs: [],
        options: {
          command:
            "node -e \"const fs=require('fs'); if (fs.existsSync('src/fail.flag')) { console.error('probe-failing'); process.exit(3) } console.log('probe-ok')\"",
          cwd: 'web',
        },
      },
    },
  }
  writeFileSync(join(dir, 'web/project.json'), `${JSON.stringify(project, null, 2)}\n`)
  symlinkSync(join(repoRoot, 'node_modules'), join(dir, 'node_modules'))
  return dir
}

const workspace = createWorkspace()
const run = (target, options) =>
  runNx(['run', `web:${target}`, '--output-style=static'], { cwd: workspace, ...options })

function warm(target) {
  const first = run(target)
  assert(first.status === 0, `${target} 首次应成功：${first.stdout.slice(0, 400)}`)
  if (first.hit) return
  const second = run(target)
  assert(
    second.status === 0 && second.hit,
    `${target} 第二次应命中缓存：${second.stdout.slice(0, 400)}`,
  )
}

function expectMissAfter(name, mutate, target = 'probe') {
  test(name, () => {
    warm(target)
    mutate()
    const res = run(target)
    assert(res.status === 0, `${name} 变更后应成功：${res.stdout.slice(0, 400)}`)
    assert(!res.hit, `${name} 变更后应使缓存失效（仍命中缓存）`)
    const again = run(target)
    assert(again.status === 0 && again.hit, `${name} 失效后的相同输入应重新命中缓存`)
  })
}

try {
  test('相同输入命中缓存且输出一致', () => {
    const first = run('probe')
    assert(first.status === 0, `首次应成功：${first.stdout.slice(0, 400)}`)
    const second = run('probe')
    assert(
      second.status === 0 && second.hit,
      `相同输入第二次应命中：${second.stdout.slice(0, 400)}`,
    )
    assert(second.stdout.includes('probe-out:v1'), `缓存应回放输出：${second.stdout.slice(0, 400)}`)
  })

  expectMissAfter('源码变更使缓存失效', () => {
    writeFileSync(join(workspace, 'web/src/input.txt'), 'v2\n')
  })

  expectMissAfter('配置变更使缓存失效', () => {
    writeFileSync(join(workspace, 'web/vite.config.js'), 'export default { mode: "x" }\n')
  })

  expectMissAfter('web 锁文件变更使缓存失效', () => {
    writeFileSync(join(workspace, 'web/package-lock.json'), `${lockJson('web')}\n`)
  })

  expectMissAfter('工具版本（.nvmrc）变更使缓存失效', () => {
    writeFileSync(join(workspace, '.nvmrc'), '22.24.1\n')
  })

  expectMissAfter('根 package-lock 变更使缓存失效', () => {
    writeFileSync(join(workspace, 'package-lock.json'), `${lockJson('cache-selftest')}\n`)
  })

  test('无关变更不使缓存失效', () => {
    warm('probe')
    writeFileSync(join(workspace, 'docs/unrelated.md'), '# unrelated changed\n')
    const res = run('probe')
    assert(res.status === 0, `无关变更后应成功：${res.stdout.slice(0, 400)}`)
    assert(res.hit, `无关变更不应使缓存失效：${res.stdout.slice(0, 400)}`)
  })

  test('失败任务不复用缓存', () => {
    warm('probe-fail')
    writeFileSync(join(workspace, 'web/src/fail.flag'), 'fail\n')
    const first = run('probe-fail')
    assert(first.status !== 0, `失败输入应非零退出，实际 ${first.status}`)
    assert(!first.hit, '失败结果不应来自缓存')
    const second = run('probe-fail')
    assert(second.status !== 0, `相同失败输入再次运行仍应失败，实际 ${second.status}`)
    assert(!second.hit, '失败结果不得被复用')
    rmSync(join(workspace, 'web/src/fail.flag'))
    const recovered = run('probe-fail')
    assert(recovered.status === 0, `移除失败输入后应成功：${recovered.stdout.slice(0, 400)}`)
  })

  test('删除输出产物后可从缓存恢复且与真实产物等价', () => {
    warm('probe-output')
    const output = join(workspace, 'web/out.txt')
    assert(existsSync(output), '首次运行应产出 out.txt')
    const fresh = readFileSync(output, 'utf8')
    rmSync(output)
    const res = run('probe-output')
    assert(res.status === 0 && res.hit, `删除产物后应命中缓存：${res.stdout.slice(0, 400)}`)
    assert(existsSync(output), '命中缓存应恢复输出产物')
    assert(readFileSync(output, 'utf8') === fresh, '恢复产物应与真实产物内容等价')
  })

  test('--skip-nx-cache 与 NX_SKIP_NX_CACHE 强制重跑等价', () => {
    warm('probe')
    const forcedFlag = runNx(['run', 'web:probe', '--output-style=static', '--skip-nx-cache'], {
      cwd: workspace,
    })
    assert(forcedFlag.status === 0 && !forcedFlag.hit, '--skip-nx-cache 应强制重跑')
    assert(forcedFlag.stdout.includes('probe-out:'), '强制重跑应输出原结果')
    const forcedEnv = run('probe', { env: { NX_SKIP_NX_CACHE: 'true' } })
    assert(forcedEnv.status === 0 && !forcedEnv.hit, 'NX_SKIP_NX_CACHE 应强制重跑')
  })

  test('真实项目白名单：仅确定性任务开启缓存', () => {
    const read = (project) => {
      const res = runNx(['show', 'project', project, '--json'])
      assert(res.status === 0, `读取 ${project} 配置失败：${res.stdout.slice(0, 300)}`)
      return JSON.parse(res.stdout).targets
    }
    const server = read('server')
    const web = read('web')
    const tooling = read('tooling')
    const integration = read('integration')
    for (const target of ['lint', 'typecheck', 'format-check', 'test-unit', 'build']) {
      assert(web[target]?.cache === true, `web:${target} 应开启缓存`)
    }
    for (const target of ['verify', 'verify-ci', 'test-unit-coverage', 'smoke', 'test-tz', 'dev']) {
      assert(web[target]?.cache !== true, `web:${target} 不应开启缓存`)
    }
    for (const target of Object.keys(server)) {
      assert(server[target]?.cache !== true, `server:${target}（Maven/Spring/服务）不应开启缓存`)
    }
    for (const target of ['fast', 'ci-stack', 'compat-static', 'smoke', 'stack-up']) {
      assert(integration[target]?.cache !== true, `integration:${target} 不应开启缓存`)
    }
    assert(tooling.checks?.cache !== true, 'tooling:checks 聚合目标不应缓存')
    for (const target of ['check-docs', 'check-legacy', 'check-contracts', 'check-test-tooling']) {
      assert(tooling[target]?.cache === true, `tooling:${target} 纯静态检查应开启缓存`)
    }
    assert(tooling['check-nx']?.cache !== true, 'tooling:check-nx 自测不应缓存')
    assert(tooling['probe-exit']?.cache !== true, 'tooling:probe-exit 不应缓存')
  })

  test('真实目标：白名单命中缓存，非白名单重复执行', () => {
    const first = runNx(['run', 'tooling:node-check', '--output-style=static'])
    assert(first.status === 0, `node-check 应成功：${first.stdout.slice(0, 300)}`)
    const second = runNx(['run', 'tooling:node-check', '--output-style=static'])
    assert(
      second.status === 0 && second.hit,
      `node-check 相同输入应命中缓存：${second.stdout.slice(0, 300)}`,
    )
    const forced = runNx(['run', 'tooling:node-check', '--output-style=static'], {
      env: { NX_SKIP_NX_CACHE: 'true' },
    })
    assert(forced.status === 0 && !forced.hit, 'node-check 强制重跑应绕过缓存')
    const probeFirst = runNx(['run', 'tooling:probe-exit', '--output-style=static'], {
      env: { NX_SELFTEST_EXIT: '0' },
    })
    const probeSecond = runNx(['run', 'tooling:probe-exit', '--output-style=static'], {
      env: { NX_SELFTEST_EXIT: '0' },
    })
    assert(probeFirst.status === 0 && !probeFirst.hit, 'probe-exit 不应缓存')
    assert(probeSecond.status === 0 && !probeSecond.hit, 'probe-exit 第二次不应命中缓存')
  })

  test('clean-cache 只清本工作区 Nx 缓存（配置边界）', () => {
    const makefile = readFileSync(join(repoRoot, 'Makefile'), 'utf8')
    const line = makefile.split('\n').find((item) => item.startsWith('clean-cache:'))
    assert(line, 'Makefile 缺少 clean-cache 目标')
    const block = makefile.slice(makefile.indexOf('clean-cache:'))
    const recipe = block.split('\n').slice(1, 4).join('\n')
    assert(recipe.includes('rm -rf .nx/cache'), `clean-cache 应只删 .nx/cache：${recipe}`)
    assert(!recipe.includes('node_modules'), 'clean-cache 不得删除依赖目录')
    assert(!/~\/\.npm|~\/\.m2/.test(recipe), 'clean-cache 不得清理全局缓存')
  })
} finally {
  rmSync(workspace, { recursive: true, force: true })
}

if (failures.length > 0) {
  console.error('nx 缓存自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`nx cache self-test ok (${passed} cases)`)
