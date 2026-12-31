#!/usr/bin/env node
// CI Job Summary（#613 T14，Q41）：汇总基准、影响范围、任务/阶段耗时、缓存状态、测试与覆盖率
// 以及 Runner 累计时间，输出 Markdown 到 stdout（workflow 追加到 $GITHUB_STEP_SUMMARY）。
//
// 数据来源：
// - $CI_METRICS_DIR/*.json：scripts/ci-run.mjs 记录的各阶段起止/成败；
// - .ci-metrics/affected.json 或环境变量 CI_AFFECTED_JSON：affected 观察结果；
// - web/coverage/coverage-summary.json：前端覆盖率；后端 JaCoCo 聚合 CSV：后端覆盖率。
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const scriptRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')

function parseArgs(argv) {
  const flags = {}
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index]
    if (!arg.startsWith('--')) continue
    const eq = arg.indexOf('=')
    if (eq > 0) flags[arg.slice(2, eq)] = arg.slice(eq + 1)
    else {
      const key = arg.slice(2)
      if (key === 'help') flags.help = true
      else flags[key] = argv[++index]
    }
  }
  return flags
}

function readJsonSafe(path) {
  try {
    return JSON.parse(readFileSync(path, 'utf8'))
  } catch {
    return null
  }
}

function readMetrics(dir) {
  if (!existsSync(dir)) return []
  const items = []
  for (const file of readdirSync(dir).filter((name) => name.endsWith('.json'))) {
    if (file === 'affected.json') continue
    const parsed = readJsonSafe(join(dir, file))
    if (parsed && parsed.name) items.push(parsed)
  }
  items.sort((a, b) => String(a.startedAt).localeCompare(String(b.startedAt)))
  return items
}

function frontendCoverage() {
  const file = join(scriptRoot, 'web/coverage/coverage-summary.json')
  const data = readJsonSafe(file)
  if (!data?.total) return null
  const { lines, statements, functions, branches } = data.total
  return {
    lines: lines?.pct,
    statements: statements?.pct,
    functions: functions?.pct,
    branches: branches?.pct,
  }
}

function backendCoverage() {
  const file = join(
    scriptRoot,
    'server/lingshu-oa-coverage-report/target/site/jacoco-aggregate/jacoco.csv',
  )
  if (!existsSync(file)) return null
  const lines = readFileSync(file, 'utf8').trim().split('\n')
  if (lines.length === 0) return null
  const header = lines[0].split(',')
  const idx = (name) => header.findIndex((column) => column.trim() === name)
  const mi = idx('LINE_MISSED')
  const ci = idx('LINE_COVERED')
  const mm = idx('METHOD_MISSED')
  const cm = idx('METHOD_COVERED')
  if (mi < 0 || ci < 0) return null
  let missed = 0
  let covered = 0
  let methodMissed = 0
  let methodCovered = 0
  for (const row of lines.slice(1)) {
    const columns = row.split(',')
    missed += Number(columns[mi]) || 0
    covered += Number(columns[ci]) || 0
    if (mm >= 0 && cm >= 0) {
      methodMissed += Number(columns[mm]) || 0
      methodCovered += Number(columns[cm]) || 0
    }
  }
  const pct = (coveredNum, missedNum) =>
    coveredNum + missedNum === 0
      ? null
      : Math.round((coveredNum / (coveredNum + missedNum)) * 1000) / 10
  return {
    lines: pct(covered, missed),
    methods: pct(methodCovered, methodMissed),
  }
}

function compactAffected(raw) {
  if (!raw) return null
  if (typeof raw === 'string') {
    try {
      return JSON.parse(raw)
    } catch {
      return null
    }
  }
  return raw
}

function formatSeconds(value) {
  return Number.isFinite(value) ? `${value}s` : '—'
}

function javaVersion() {
  try {
    const pom = readFileSync(join(scriptRoot, 'server/pom.xml'), 'utf8')
    return /<java\.version>\s*([^<\s]+)\s*<\/java\.version>/.exec(pom)?.[1] ?? '—'
  } catch {
    return '—'
  }
}

function main() {
  const flags = parseArgs(process.argv.slice(2))
  if (flags.help) {
    console.log('用法：node scripts/ci-summary.mjs [--metrics-dir <dir>]')
    return 0
  }
  const metricsDir = resolve(
    scriptRoot,
    flags['metrics-dir'] || process.env.CI_METRICS_DIR || '.ci-metrics',
  )
  const metrics = readMetrics(metricsDir)
  const affectedFile = join(metricsDir, 'affected.json')
  const affected = compactAffected(
    existsSync(affectedFile) ? readJsonSafe(affectedFile) : (process.env.CI_AFFECTED_JSON ?? null),
  )
  const runId = process.env.GITHUB_RUN_ID
  const serverUrl = process.env.GITHUB_SERVER_URL || 'https://github.com'
  const repository = process.env.GITHUB_REPOSITORY || 'lautung/lingshu-oa'
  const runUrl = runId ? `${serverUrl}/${repository}/actions/runs/${runId}` : null

  const lines = []
  lines.push('## CI 性能与质量摘要（#613 Q41）')
  lines.push('')
  lines.push('### 基准')
  lines.push('')
  lines.push(
    `- 提交：\`${process.env.GITHUB_SHA || 'local'}\`（${process.env.GITHUB_REF_NAME || 'local'}，事件 ${process.env.GITHUB_EVENT_NAME || 'local'}，模式 ${process.env.CI_MODE || process.env.INPUT_MODE || 'default'}）`,
  )
  if (runUrl) lines.push(`- 运行：${runUrl}`)
  if (affected) {
    lines.push(
      `- 影响基准：\`${affected.base || '（回退全量）'}\`（来源：${affected.baseSource || 'unknown'}）`,
    )
  }
  lines.push('')

  lines.push('### 影响范围（观察模式）')
  lines.push('')
  if (affected) {
    lines.push(
      `- 选择模式：\`${affected.mode || 'affected'}\`${affected.reason ? ` — ${affected.reason}` : ''}`,
    )
    lines.push(`- 选中项目：${(affected.projects || []).join(', ') || '（无）'}`)
    const tasks = (affected.tasks || []).map((task) => `${task.project}:${task.target}`)
    lines.push(`- 选中任务：${tasks.join(' ') || '（无）'}`)
    if (Array.isArray(affected.reasons) && affected.reasons.length > 0) {
      lines.push(`- 原因：${affected.reasons.join('；')}`)
    }
    lines.push(
      `- 对照：${affected.observe === false ? '已启用缩范围' : '观察模式——本次仍执行完整门禁，不缩减必需检查'}`,
    )
  } else {
    lines.push('- 未提供 affected 观察结果（回退完整门禁）')
  }
  lines.push('')

  lines.push('### 任务与耗时')
  lines.push('')
  if (metrics.length === 0) {
    lines.push('- 未记录阶段指标（CI_METRICS_DIR 为空）')
  } else {
    lines.push('| 阶段 | 结果 | 墙钟 (s) |')
    lines.push('|---|---|---|')
    for (const item of metrics) {
      lines.push(
        `| ${item.name} | ${item.ok ? 'success' : `failed(${item.exitCode ?? '?'})`} | ${formatSeconds(item.wallSeconds)} |`,
      )
    }
    const total = metrics.reduce((sum, item) => sum + (Number(item.wallSeconds) || 0), 0)
    lines.push('')
    lines.push(
      `- Runner 累计（阶段合计）：${formatSeconds(Math.round(total * 10) / 10)}；阶段数：${metrics.length}；失败阶段：${metrics.filter((item) => !item.ok).length}`,
    )
  }
  lines.push('')

  lines.push('### 缓存与工具版本')
  lines.push('')
  lines.push(
    `- 缓存：${process.env.CI_CACHE_SUMMARY || 'npm（根与 web 锁文件分离）、Maven（server POM）、Playwright、ZAP、Buildx（scope server/web）；Nx 任务缓存仅本地/工作树内，CI 不跨运行复用'}`,
  )
  lines.push(
    `- 工具：Node ${process.version} / Java ${javaVersion()} / Runner ${process.env.RUNNER_OS || '—'} ${process.env.RUNNER_ARCH || ''}`,
  )
  lines.push('')

  lines.push('### 质量指标')
  lines.push('')
  const fe = frontendCoverage()
  if (fe) {
    lines.push(
      `- 前端覆盖率：lines ${fe.lines}% / statements ${fe.statements}% / functions ${fe.functions}% / branches ${fe.branches}%`,
    )
  } else {
    lines.push('- 前端覆盖率：本次未产出（或非前端 job）')
  }
  const be = backendCoverage()
  if (be) {
    lines.push(`- 后端覆盖率（JaCoCo 聚合）：lines ${be.lines}% / methods ${be.methods}%`)
  } else {
    lines.push('- 后端覆盖率：本次未产出（或非后端 job）')
  }
  for (const item of metrics) {
    if (item.tests) {
      lines.push(`- ${item.name} 测试数：${JSON.stringify(item.tests)}`)
    }
  }
  lines.push('')

  console.log(lines.join('\n'))
  return 0
}

process.exitCode = main()
