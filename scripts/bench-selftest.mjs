#!/usr/bin/env node
// bench.mjs 离线自测（#613 T01）：
// - 成功样本落盘并抽取指标；失败任务返回非零且不计入成功统计；
// - 变更样本在结束后（含失败）恢复原文件；
// - ready 步骤以端口可连接为就绪信号并收起子进程；
// - report 能读取结果并生成 Markdown/JSON。
import { spawnSync } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import net from 'node:net'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const benchScript = join(repoRoot, 'scripts', 'bench.mjs')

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

function runBench(args) {
  return spawnSync(process.execPath, [benchScript, ...args], {
    cwd: repoRoot,
    encoding: 'utf8',
    timeout: 60000,
  })
}

function makeSandbox() {
  const root = mkdtempSync(join(tmpdir(), 'bench-selftest-'))
  const out = join(root, 'out')
  const sandbox = join(root, 'repo')
  mkdirSync(out, { recursive: true })
  mkdirSync(sandbox, { recursive: true })
  writeFileSync(join(sandbox, 'sample.txt'), 'original\n')
  return { root, out, sandbox }
}

function freePort() {
  return new Promise((resolvePromise, reject) => {
    const server = net.createServer()
    server.once('error', reject)
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address()
      server.close(() => resolvePromise(port))
    })
  })
}

const sandbox = makeSandbox()
try {
  const port = await freePort()
  const scenarioFile = join(sandbox.root, 'scenarios.json')
  const scenarioDefs = [
    {
      id: 'S1',
      title: '成功样本与指标',
      kind: 'local',
      defaultRuns: 2,
      variants: {
        baseline: {
          steps: [
            {
              name: 'ok',
              command: "printf 'Tests  7 passed (7)\\nTests 12 passed (12)\\n'",
              metrics: [{ name: 'tests', pattern: 'Tests\\s+(\\d+) passed', aggregate: 'last' }],
            },
          ],
        },
        after: {
          changes: [{ file: 'sample.txt', append: 'changed\n' }],
          steps: [{ name: 'saw-change', command: 'grep -q changed sample.txt' }],
        },
      },
    },
    {
      id: 'S2',
      title: '失败样本不计成功',
      kind: 'local',
      defaultRuns: 2,
      variants: {
        baseline: { steps: [{ name: 'boom', command: 'exit 3' }] },
      },
    },
    {
      id: 'S3',
      title: '就绪端口步骤',
      kind: 'local',
      defaultRuns: 1,
      variants: {
        baseline: {
          steps: [
            {
              name: 'serve-then-ready',
              command: `node -e "require('net').createServer().listen(${port}, '127.0.0.1')"`,
              ready: { port, timeoutMs: 15000 },
            },
          ],
        },
      },
    },
  ]
  writeFileSync(scenarioFile, JSON.stringify(scenarioDefs, null, 2))

  test('成功样本落盘并抽取指标', () => {
    const res = runBench([
      'run',
      'S1',
      '--scenario-file',
      scenarioFile,
      '--root',
      sandbox.sandbox,
      '--out',
      sandbox.out,
      '--label',
      'ok',
      '--runs',
      '2',
    ])
    assert(res.status === 0, `命令应成功，实际 ${res.status}\n${res.stderr}`)
    const store = JSON.parse(readFileSync(join(sandbox.out, 'ok', 'local.json'), 'utf8'))
    const entry = store.scenarios.S1.variants.baseline
    assert(entry.runs.length === 2, `应有 2 个样本，实际 ${entry.runs.length}`)
    assert(
      entry.runs.every((run) => run.ok),
      '两个样本都应成功',
    )
    assert(
      entry.runs[0].steps[0].metrics.tests === 12,
      `应抽取最后一次 Tests 指标 12：${JSON.stringify(entry.runs[0].steps[0])}`,
    )
    assert(existsSync(join(sandbox.out, 'ok', entry.runs[0].steps[0].log)), '步骤日志应存在')
  })

  test('变更样本运行后恢复原文件', () => {
    const res = runBench([
      'run',
      'S1',
      '--scenario-file',
      scenarioFile,
      '--root',
      sandbox.sandbox,
      '--out',
      sandbox.out,
      '--label',
      'after',
      '--variant',
      'after',
      '--runs',
      '2',
    ])
    assert(res.status === 0, `变更样本应成功，实际 ${res.status}\n${res.stderr}`)
    assert(
      readFileSync(join(sandbox.sandbox, 'sample.txt'), 'utf8') === 'original\n',
      '运行后应恢复原文件内容',
    )
  })

  test('失败任务返回非零且不计入成功样本', () => {
    const res = runBench([
      'run',
      'S2',
      '--scenario-file',
      scenarioFile,
      '--root',
      sandbox.sandbox,
      '--out',
      sandbox.out,
      '--label',
      'fail',
      '--runs',
      '2',
    ])
    assert(res.status !== null && res.status !== 0, `失败样本应让 CLI 非零退出，实际 ${res.status}`)
    const store = JSON.parse(readFileSync(join(sandbox.out, 'fail', 'local.json'), 'utf8'))
    const entry = store.scenarios.S2.variants.baseline
    assert(entry.runs.length === 2, '失败样本仍应保存在原始结果里')
    assert(
      entry.runs.every((run) => run.ok === false),
      '失败样本必须标记 ok=false',
    )
    assert(
      entry.runs.every((run) => run.exitCode === 3),
      `应保留退出码 3：${JSON.stringify(entry.runs)}`,
    )
  })

  test('ready 步骤等待端口就绪并收起子进程', () => {
    const res = runBench([
      'run',
      'S3',
      '--scenario-file',
      scenarioFile,
      '--root',
      sandbox.sandbox,
      '--out',
      sandbox.out,
      '--label',
      'ready',
      '--runs',
      '1',
    ])
    assert(res.status === 0, `ready 步骤应成功，实际 ${res.status}\n${res.stderr}\n${res.stdout}`)
    const store = JSON.parse(readFileSync(join(sandbox.out, 'ready', 'local.json'), 'utf8'))
    assert(store.scenarios.S3.variants.baseline.runs[0].ok === true, 'ready 样本应为成功')
    const probe = spawnSync(
      process.execPath,
      [
        '-e',
        `require('net').connect(${port}, '127.0.0.1').on('connect', () => process.exit(0)).on('error', () => process.exit(2))`,
      ],
      { timeout: 5000 },
    )
    assert(
      probe.status === 2 || probe.status === 1,
      `样本结束后端口应已释放，实际探针退出码 ${probe.status}`,
    )
  })

  test('report 输出成功统计与失败样本说明', () => {
    const mdOut = join(sandbox.root, 'report.md')
    const jsonOut = join(sandbox.root, 'report.json')
    const res = runBench([
      'report',
      '--dir',
      join(sandbox.out, 'fail'),
      '--md-out',
      mdOut,
      '--json-out',
      jsonOut,
    ])
    assert(res.status === 0, `report 应成功，实际 ${res.status}\n${res.stderr}`)
    const markdown = readFileSync(mdOut, 'utf8')
    assert(markdown.includes('B01') || markdown.includes('S2'), '报告应列出场景行')
    assert(markdown.includes('失败样本'), '报告应单列失败样本')
    assert(existsSync(jsonOut), '应写出合并 JSON')
  })
} finally {
  rmSync(sandbox.root, { recursive: true, force: true })
}

if (failures.length > 0) {
  console.error('bench 自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`bench self-test ok (${passed} cases)`)
