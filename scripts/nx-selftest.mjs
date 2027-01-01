#!/usr/bin/env node
// Nx 项目图与任务调度离线自测（#613 T03）：
// - 五个逻辑项目可发现（server/web/tooling/integration/perf），Server 保持一个 Reactor 项目；
// - 代表性目标复用原生命令执行，失败退出码原样传递；
// - 默认关闭任务缓存（连续两次执行都真实运行命令，不复用结果）；
// - 静态兼容不依赖后端，真栈 smoke 依赖服务就绪（stack-up）。
// 依赖根 node_modules（nx）；缺失时跳过并说明（例如缺根的极简快照）。
import { spawnSync } from 'node:child_process'
import { existsSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const nxBin = join(repoRoot, 'node_modules', '.bin', 'nx')

let passed = 0
const failures = []
const skipped = []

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
  console.log('nx self-test skipped：缺少根 node_modules（先 npm ci）')
  process.exit(0)
}

function runNx(args, extraEnv = {}) {
  const result = spawnSync(nxBin, args, {
    cwd: repoRoot,
    encoding: 'utf8',
    timeout: 120000,
    env: {
      ...process.env,
      NX_DAEMON: 'false',
      NX_TUI: 'false',
      ...extraEnv,
    },
  })
  return {
    status: result.status,
    stdout: `${result.stdout ?? ''}${result.stderr ?? ''}`,
    error: result.error,
  }
}

test('五个逻辑项目可发现', () => {
  const res = runNx(['show', 'projects'])
  assert(res.status === 0, `nx show projects 失败：${res.stdout.slice(0, 400)}`)
  const projects = res.stdout
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
  for (const name of ['server', 'web', 'tooling', 'integration', 'perf']) {
    assert(projects.includes(name), `缺少项目 ${name}：${projects.join(',')}`)
  }
})

test('任务图区分构建/质量/就绪且无伪依赖', () => {
  const read = (project) => {
    const res = runNx(['show', 'project', project, '--json'])
    assert(res.status === 0, `nx show project ${project} 失败：${res.stdout.slice(0, 300)}`)
    return JSON.parse(res.stdout)
  }
  const server = read('server')
  const web = read('web')
  const integration = read('integration')
  assert(server.targets.build?.options?.command?.includes('mvn'), 'server:build 应调用原生 mvn')
  assert(web.targets.build?.options?.command?.includes('npm'), 'web:build 应调用原生 npm 脚本')
  const verifyStatic = web.targets['verify-static']
  assert(
    Array.isArray(verifyStatic?.dependsOn) &&
      ['lint', 'typecheck', 'format-check'].every((dep) => verifyStatic.dependsOn.includes(dep)),
    'web:verify-static 应聚合 lint/typecheck/format-check（共享前置只执行一次）',
  )
  assert(
    verifyStatic.dependsOn.some(
      (dep) => dep?.target === 'checks' && dep?.projects?.includes('tooling'),
    ),
    'web:verify-static 应依赖 tooling:checks（纯静态检查）',
  )
  assert(
    web.targets.lint?.options?.command?.includes('npm run lint'),
    'web:lint 应复用原生 npm 脚本',
  )
  const compat = integration.targets['compat-static']
  assert(compat, 'integration 缺少 compat-static 目标')
  assert(!compat.dependsOn || compat.dependsOn.length === 0, '静态兼容不应依赖后端构建/服务')
  const smoke = integration.targets.smoke
  assert(
    Array.isArray(smoke?.dependsOn) && smoke.dependsOn.includes('stack-up'),
    'integration:smoke 应等待 stack-up（服务健康就绪）',
  )
  const stackUp = integration.targets['stack-up']
  assert(
    stackUp?.options?.command?.includes('--wait'),
    'integration:stack-up 应等待 Compose 健康检查',
  )
})

test('代表性目标复用原生命令并成功退出', () => {
  const res = runNx(['run', 'tooling:node-check', '--output-style=static', '--skip-nx-cache'])
  assert(
    res.status === 0,
    `tooling:node-check 应成功，实际 ${res.status}：${res.stdout.slice(0, 400)}`,
  )
  assert(
    res.stdout.includes('check-node-version.mjs'),
    `输出应显示原生命令：${res.stdout.slice(0, 400)}`,
  )
})

test('任务失败时退出码非零并传播原因', () => {
  const ok = runNx(['run', 'tooling:probe-exit', '--output-style=static'], {
    NX_SELFTEST_EXIT: '0',
  })
  assert(ok.status === 0, `探针退出 0 应成功，实际 ${ok.status}`)
  const failed = runNx(['run', 'tooling:probe-exit', '--output-style=static'], {
    NX_SELFTEST_EXIT: '7',
  })
  assert(failed.status !== 0, `探针退出 7 应让 nx 非零退出，实际 ${failed.status}`)
  assert(
    failed.stdout.includes('Failed tasks') || failed.stdout.includes('non-zero status'),
    `应保留失败原因：${failed.stdout.slice(0, 400)}`,
  )
})

test('默认关闭任务缓存：未列入白名单的目标重复执行仍运行命令', () => {
  const first = runNx(['run', 'tooling:probe-exit', '--output-style=static'], {
    NX_SELFTEST_EXIT: '0',
  })
  const second = runNx(['run', 'tooling:probe-exit', '--output-style=static'], {
    NX_SELFTEST_EXIT: '0',
  })
  assert(first.status === 0 && second.status === 0, '两次执行都应成功')
  assert(
    first.stdout.includes('PATH=') && second.stdout.includes('PATH='),
    `两次都应真实运行命令：${second.stdout.slice(0, 400)}`,
  )
  assert(!/read the output from the cache/i.test(second.stdout), '默认不应命中任务缓存')
})

if (failures.length > 0) {
  console.error('nx 自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(
  `nx self-test ok (${passed} cases${skipped.length ? `，${skipped.length} skipped` : ''})`,
)
