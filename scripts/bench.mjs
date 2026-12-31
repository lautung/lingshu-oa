#!/usr/bin/env node
// 性能基准计时入口（#613 T01）。
//
// 子命令：
//   node scripts/bench.mjs list
//   node scripts/bench.mjs run <B01,...|all-local> [--runs N] [--variant baseline|after]
//        [--label <name>] [--out <dir>] [--root <dir>] [--warmup N] [--resume] [--keep-isolated]
//   node scripts/bench.mjs import-ci --workflow CI|Regression|Release --run <id,...>
//        [--label <name>] [--out <dir>] [--root <dir>]
//   node scripts/bench.mjs report --dir <dir> [--md-out <file>] [--json-out <file>]
//
// 约定：
// - 每个样本按步骤串行执行；任一步骤非零退出即样本失败并停止后续步骤。
// - 失败样本保留在原始结果里、不计入成功统计（中位数/极值只取成功样本），
//   CLI 整体以非零退出（1）并列出失败项。
// - 本地结果落在 <out>/<label>/local.json，CI 导入结果落在 <out>/<label>/ci.json；
//   每个样本每个步骤的完整日志在 <out>/<label>/logs/ 下。
import { spawn, spawnSync } from 'node:child_process'
import {
  closeSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  openSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import {
  arch as osArch,
  cpus,
  platform as osPlatform,
  release as osRelease,
  tmpdir,
  totalmem,
} from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import net from 'node:net'
import { scenariosById, scenarios } from './bench-scenarios.mjs'

const scriptRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const DEFAULT_OUT = 'docs/testing/evidence/bench'
const activeChildren = new Set()

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => {
    for (const pid of activeChildren) killGroup(pid, 'SIGTERM')
    process.exit(signal === 'SIGINT' ? 130 : 143)
  })
}

function parseArgs(argv) {
  const positional = []
  const flags = {}
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index]
    if (arg === '--') {
      positional.push(...argv.slice(index + 1))
      break
    }
    if (!arg.startsWith('--')) {
      positional.push(arg)
      continue
    }
    const eq = arg.indexOf('=')
    if (eq > 0) {
      flags[arg.slice(2, eq)] = arg.slice(eq + 1)
      continue
    }
    const key = arg.slice(2)
    if (['verbose', 'help', 'keep-isolated', 'resume'].includes(key)) {
      flags[key] = true
    } else {
      const value = argv[++index]
      if (value === undefined) throw new Error(`缺少 --${key} 的值`)
      flags[key] = value
    }
  }
  return { positional, flags }
}

function round(value, digits = 1) {
  const factor = 10 ** digits
  return Math.round(value * factor) / factor
}

function sleep(ms) {
  return new Promise((resolvePromise) => setTimeout(resolvePromise, ms))
}

function killGroup(pid, signal) {
  try {
    process.kill(-pid, signal)
  } catch {
    try {
      process.kill(pid, signal)
    } catch {
      // 进程已退出
    }
  }
}

function commandFirstLine(cwd, command, args) {
  const result = spawnSync(command, args, { cwd, encoding: 'utf8' })
  const text = `${result.stdout ?? ''}\n${result.stderr ?? ''}`.trim()
  return text.split('\n')[0]?.trim() ?? ''
}

function captureEnv(root) {
  const git = (args) => spawnSync('git', args, { cwd: root, encoding: 'utf8' }).stdout?.trim() ?? ''
  return {
    capturedAt: new Date().toISOString(),
    commit: git(['rev-parse', 'HEAD']),
    branch: git(['rev-parse', '--abbrev-ref', 'HEAD']),
    dirty: git(['status', '--porcelain']).length > 0,
    node: process.version,
    npm: commandFirstLine(root, 'npm', ['--version']),
    java: commandFirstLine(root, 'java', ['-version']),
    mvn: commandFirstLine(root, 'mvn', ['-v']),
    os: `${osPlatform()} ${osRelease()} (${osArch()})`,
    cpu: cpus()[0]?.model?.trim() ?? 'unknown',
    cpuCount: cpus().length,
    memoryGb: round(totalmem() / 1024 ** 3, 1),
    tz: process.env.TZ ?? Intl.DateTimeFormat().resolvedOptions().timeZone,
  }
}

function readMetrics(logPath, metrics) {
  if (!metrics || metrics.length === 0) return undefined
  const text = readFileSync(logPath, 'utf8')
  const result = {}
  for (const metric of metrics) {
    const pattern = new RegExp(metric.pattern, 'g')
    const values = []
    let match
    while ((match = pattern.exec(text)) !== null) {
      const parsed = Number(match[metric.group ?? 1])
      if (Number.isFinite(parsed)) values.push(parsed)
      if (match.index === pattern.lastIndex) pattern.lastIndex += 1
    }
    if (values.length === 0) {
      result[metric.name] = null
      continue
    }
    const aggregate = metric.aggregate ?? 'last'
    result[metric.name] =
      aggregate === 'sum'
        ? values.reduce((sum, value) => sum + value, 0)
        : aggregate === 'first'
          ? values[0]
          : values.at(-1)
  }
  return result
}

function connectOnce(port, host, timeoutMs = 250) {
  return new Promise((resolvePromise) => {
    const socket = net.connect({ port, host })
    let settled = false
    const finish = (ok) => {
      if (settled) return
      settled = true
      socket.destroy()
      resolvePromise(ok)
    }
    socket.setTimeout(timeoutMs)
    socket.once('connect', () => finish(true))
    socket.once('timeout', () => finish(false))
    socket.once('error', () => finish(false))
  })
}

async function runCommandStep(step, context) {
  const started = process.hrtime.bigint()
  const fd = openSync(context.logPath, 'w')
  const child = spawn('/bin/sh', ['-c', step.command], {
    cwd: context.root,
    env: context.env,
    stdio: ['ignore', fd, fd],
    detached: true,
  })
  activeChildren.add(child.pid)
  let timedOut = false
  let timer = null
  if (step.timeoutMs) {
    timer = setTimeout(() => {
      timedOut = true
      killGroup(child.pid, 'SIGTERM')
    }, step.timeoutMs)
  }
  const outcome = await new Promise((resolvePromise) => {
    let finished = false
    const finish = (value) => {
      if (finished) return
      finished = true
      resolvePromise(value)
    }
    child.on('error', (error) => finish({ exitCode: null, signal: null, error: error.message }))
    child.on('exit', (code, signal) => finish({ exitCode: code, signal, error: null }))
  })
  if (timer) clearTimeout(timer)
  activeChildren.delete(child.pid)
  closeSync(fd)
  const wallMs = round(Number(process.hrtime.bigint() - started) / 1e6)
  const ok = outcome.exitCode === 0 && !timedOut && !outcome.error
  const metrics = ok ? readMetrics(context.logPath, step.metrics) : undefined
  return {
    name: step.name,
    ok,
    exitCode: outcome.exitCode,
    signal: outcome.signal,
    timedOut,
    error: timedOut ? `超时（${step.timeoutMs}ms）` : outcome.error,
    wallMs,
    log: context.relLogPath,
    ...(metrics ? { metrics } : {}),
  }
}

async function runReadyStep(step, context) {
  const { port, host = '127.0.0.1', timeoutMs = 180000 } = step.ready
  if (await connectOnce(port, host, 200)) {
    return {
      name: step.name,
      ok: false,
      exitCode: null,
      signal: null,
      timedOut: false,
      error: `端口 ${host}:${port} 启动前已被占用，无法区分就绪信号`,
      wallMs: 0,
      log: context.relLogPath,
    }
  }
  const started = process.hrtime.bigint()
  const fd = openSync(context.logPath, 'w')
  const child = spawn('/bin/sh', ['-c', step.command], {
    cwd: context.root,
    env: context.env,
    stdio: ['ignore', fd, fd],
    detached: true,
  })
  activeChildren.add(child.pid)
  let exited = null
  child.on('exit', (code, signal) => {
    exited = { code, signal }
  })
  child.on('error', (error) => {
    exited = { code: null, signal: null, error: error.message }
  })
  let ready = false
  let timedOut = false
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    if (exited) break
    if (await connectOnce(port, host, 200)) {
      ready = true
      break
    }
    await sleep(100)
  }
  if (!ready && !exited) timedOut = true
  const wallMs = round(Number(process.hrtime.bigint() - started) / 1e6)
  // 收起进程组并等端口释放，避免相邻样本互相污染。
  if (!exited) {
    killGroup(child.pid, 'SIGTERM')
    for (let i = 0; i < 50 && !exited; i += 1) await sleep(100)
    if (!exited) {
      killGroup(child.pid, 'SIGKILL')
      for (let i = 0; i < 20 && !exited; i += 1) await sleep(100)
    }
  }
  for (let i = 0; i < 50; i += 1) {
    if (!(await connectOnce(port, host, 150))) break
    await sleep(100)
  }
  activeChildren.delete(child.pid)
  closeSync(fd)
  const ok = ready && !timedOut
  return {
    name: step.name,
    ok,
    exitCode: exited?.code ?? null,
    signal: exited?.signal ?? null,
    timedOut,
    error: ok
      ? null
      : timedOut
        ? `等待端口 ${host}:${port} 超时（${timeoutMs}ms）`
        : (exited?.error ?? `进程在端口就绪前退出（exit ${exited?.code ?? '?'}）`),
    wallMs,
    log: context.relLogPath,
  }
}

async function runStep(step, context) {
  if (step.ready) return runReadyStep(step, context)
  return runCommandStep(step, context)
}

function applyChanges(changes) {
  if (!changes || changes.length === 0) return () => {}
  const saved = []
  for (const change of changes) {
    const absolute = resolve(change.root, change.file)
    if (!existsSync(absolute)) {
      throw new Error(`变更样本文件不存在：${change.file}`)
    }
    const original = readFileSync(absolute, 'utf8')
    saved.push({ absolute, original })
    writeFileSync(absolute, `${original}${change.append}`, 'utf8')
  }
  return () => {
    for (const item of saved.reverse()) {
      writeFileSync(item.absolute, item.original, 'utf8')
    }
  }
}

async function runSample(scenario, variant, variantName, sample, options) {
  const variantDef = scenario.variants?.[variantName] ?? variant
  const steps = variantDef.steps
  const envChanges = { ...(variantDef.env ?? {}), ...(scenario.env ?? {}) }
  const logDir = join(options.outDir, options.label, 'logs')
  mkdirSync(logDir, { recursive: true })
  let restoreChanges = () => {}
  let isolatedDir = null
  try {
    const changes = (variantDef.changes ?? []).map((change) => ({
      ...change,
      root: options.root,
    }))
    restoreChanges = applyChanges(changes)
    if (scenario.isolated) {
      isolatedDir = mkdtempSync(join(tmpdir(), 'lingshu-bench-'))
    }
    const env = {
      ...process.env,
      ...envChanges,
      ...(isolatedDir ? { BENCH_ISOLATED: isolatedDir } : {}),
    }
    delete env.MAKEFLAGS
    delete env.MAKELEVEL
    const started = process.hrtime.bigint()
    const stepResults = []
    let ok = true
    for (const step of steps) {
      const logName = `${scenario.id}-${variantName}-run${sample}-${step.name}.log`
      const context = {
        root: options.root,
        env,
        logPath: join(logDir, logName),
        relLogPath: join('logs', logName),
      }
      const result = await runStep(step, context)
      stepResults.push(result)
      if (options.flags.verbose) {
        console.log(
          `  ${scenario.id} ${variantName} #${sample} ${step.name}: ${result.ok ? 'ok' : 'FAIL'} ${(result.wallMs / 1000).toFixed(1)}s`,
        )
      }
      if (!result.ok) {
        ok = false
        break
      }
    }
    const wallMs = round(Number(process.hrtime.bigint() - started) / 1e6)
    return {
      sample,
      ok,
      exitCode: ok ? 0 : (stepResults.at(-1)?.exitCode ?? 1),
      wallMs,
      steps: stepResults,
    }
  } catch (error) {
    return {
      sample,
      ok: false,
      exitCode: 1,
      wallMs: 0,
      error: error.message,
      steps: [],
    }
  } finally {
    restoreChanges()
    if (isolatedDir && !options.flags['keep-isolated']) {
      rmSync(isolatedDir, { recursive: true, force: true })
    }
  }
}

function loadJson(filePath, fallback) {
  if (!existsSync(filePath)) return fallback
  try {
    return JSON.parse(readFileSync(filePath, 'utf8'))
  } catch (error) {
    throw new Error(`无法解析已有结果 ${filePath}：${error.message}`, { cause: error })
  }
}

function writeJson(filePath, value) {
  mkdirSync(dirname(filePath), { recursive: true })
  writeFileSync(filePath, `${JSON.stringify(value, null, 2)}\n`, 'utf8')
}

function loadCustomScenarios(filePath) {
  if (!filePath) return []
  const parsed = JSON.parse(readFileSync(filePath, 'utf8'))
  const list = Array.isArray(parsed) ? parsed : parsed.scenarios
  if (!Array.isArray(list)) throw new Error(`${filePath} 里没有场景数组`)
  return list.map((scenario) => ({
    kind: 'local',
    variants: scenario.steps
      ? { baseline: { steps: scenario.steps, changes: scenario.changes, env: scenario.env } }
      : scenario.variants,
    ...scenario,
  }))
}

function resolveScenario(id, custom) {
  const fromCustom = custom.find((scenario) => scenario.id === id)
  if (fromCustom) return fromCustom
  return scenariosById.get(id)
}

function scenarioSteps(scenario, variantName) {
  return scenario.variants?.[variantName]?.steps ?? null
}

async function commandRun(args, flags) {
  const root = resolve(flags.root ?? scriptRoot)
  const outBase = resolve(root, flags.out ?? DEFAULT_OUT)
  const label = flags.label ?? 'baseline'
  const variantName = flags.variant ?? 'baseline'
  const custom = loadCustomScenarios(flags['scenario-file'])
  let ids = args[0] && args[0] !== 'all-local' ? args[0].split(',') : null
  if (!ids || args[0] === 'all-local') {
    ids = [...scenarios, ...custom]
      .filter((scenario) => scenario.kind !== 'ci')
      .filter((scenario) => {
        if (variantName === 'baseline' && scenario.sharesBaselineWith) return false
        return Boolean(scenarioSteps(scenario, variantName))
      })
      .map((scenario) => scenario.id)
  }
  const localFile = join(outBase, label, 'local.json')
  const store = flags.resume
    ? loadJson(localFile, { label, generatedAt: null, env: null, scenarios: {} })
    : { label, generatedAt: null, env: null, scenarios: {} }
  store.env = captureEnv(root)
  store.generatedAt = new Date().toISOString()

  let failedSamples = 0
  for (const id of ids) {
    const scenario = resolveScenario(id, custom)
    if (!scenario) throw new Error(`未知场景：${id}`)
    if (scenario.kind === 'ci') {
      throw new Error(`${id} 是 CI 场景，请用 import-ci 导入 GitHub Actions 运行记录`)
    }
    const steps = scenarioSteps(scenario, variantName)
    if (!steps) throw new Error(`${id} 未定义 variant=${variantName}`)
    const runs = Number(flags.runs ?? scenario.defaultRuns ?? 3)
    const warmupRuns = Number(flags.warmup ?? scenario.warmupRuns ?? 0)
    const options = { root, outDir: outBase, label, flags }
    const variantDef = scenario.variants?.[variantName] ?? {}
    console.log(
      `▶ ${scenario.id} ${scenario.title}（variant=${variantName}，runs=${runs}${warmupRuns ? `，warmup=${warmupRuns}` : ''}）`,
    )
    for (let w = 0; w < warmupRuns; w += 1) {
      await runSample(scenario, variantDef, variantName, `warmup${w + 1}`, options)
    }
    const samples = []
    for (let index = 1; index <= runs; index += 1) {
      process.stdout.write(`  ${scenario.id} #${index} ... `)
      const sample = await runSample(scenario, variantDef, variantName, index, options)
      samples.push(sample)
      if (sample.ok) {
        const stepText = sample.steps
          .map((step) => `${step.name}=${(step.wallMs / 1000).toFixed(1)}s`)
          .join(' ')
        console.log(`ok ${(sample.wallMs / 1000).toFixed(1)}s（${stepText}）`)
      } else {
        failedSamples += 1
        const failedStep = sample.steps.find((step) => !step.ok)
        console.log(
          `FAIL（${sample.error ?? `${failedStep?.name ?? '?'} exit=${failedStep?.exitCode ?? '?'}`}）`,
        )
      }
    }
    const entry = {
      id: scenario.id,
      title: scenario.title,
      variant: variantName,
      cacheState: scenario.cacheState ?? null,
      scope: scenario.scope ?? '',
      preconditions: scenario.preconditions ?? '',
      reproduce: scenario.reproduce ?? '',
      warmupRuns,
      runs: samples,
    }
    store.scenarios[scenario.id] ??= { variants: {} }
    store.scenarios[scenario.id].variants[variantName] = entry
    writeJson(localFile, store)
  }
  console.log(`原始结果：${localFile}`)
  if (failedSamples > 0) {
    console.error(`✗ ${failedSamples} 个样本失败（已保留在结果中，不计入成功统计）`)
    return 1
  }
  return 0
}

function parseRepoSlug(root) {
  const remote = spawnSync('git', ['remote', 'get-url', 'origin'], {
    cwd: root,
    encoding: 'utf8',
  }).stdout?.trim()
  if (!remote) throw new Error('无法读取 git remote origin')
  const match = /github\.com[:/]([^/]+\/[^/.]+?)(?:\.git)?$/.exec(remote)
  if (!match) throw new Error(`无法从 remote 解析 GitHub 仓库：${remote}`)
  return match[1]
}

function ghJson(root, endpoint) {
  const result = spawnSync('gh', ['api', endpoint], { cwd: root, encoding: 'utf8' })
  if (result.status !== 0) {
    throw new Error(`gh api ${endpoint} 失败：${(result.stderr || result.stdout).trim()}`)
  }
  return JSON.parse(result.stdout)
}

function secondsBetween(laterIso, earlierIso) {
  return round((new Date(laterIso).getTime() - new Date(earlierIso).getTime()) / 1000)
}

function normalizeRun(root, slug, workflow, runId) {
  const run = ghJson(root, `repos/${slug}/actions/runs/${runId}`)
  const jobsPayload = ghJson(root, `repos/${slug}/actions/runs/${runId}/jobs?per_page=100`)
  const jobs = jobsPayload.jobs.map((job) => {
    const steps = (job.steps ?? []).map((step) => ({
      name: step.name,
      conclusion: step.conclusion,
      durationSeconds:
        step.started_at && step.completed_at
          ? secondsBetween(step.completed_at, step.started_at)
          : null,
    }))
    return {
      id: job.id,
      name: job.name,
      conclusion: job.conclusion,
      runnerName: job.runner_name ?? null,
      startedAt: job.started_at ?? null,
      completedAt: job.completed_at ?? null,
      durationSeconds:
        job.started_at && job.completed_at
          ? secondsBetween(job.completed_at, job.started_at)
          : null,
      queueSeconds: job.started_at ? secondsBetween(job.started_at, run.created_at) : null,
      steps,
    }
  })
  const started = jobs
    .map((job) => job.startedAt)
    .filter(Boolean)
    .sort()
  const completed = jobs
    .map((job) => job.completedAt)
    .filter(Boolean)
    .sort()
  const runnerSeconds = jobs.reduce((sum, job) => sum + (job.durationSeconds ?? 0), 0)
  return {
    workflow,
    runId: String(runId),
    title: run.display_title ?? run.name,
    event: run.event,
    branch: run.head_branch,
    headSha: run.head_sha,
    conclusion: run.conclusion,
    url: run.html_url,
    createdAt: run.created_at,
    wallSeconds:
      started.length && completed.length ? secondsBetween(completed.at(-1), started[0]) : null,
    queueSeconds: started.length ? secondsBetween(started[0], run.created_at) : null,
    runnerSeconds: round(runnerSeconds),
    jobs,
  }
}

function commandImportCi(flags) {
  const root = resolve(flags.root ?? scriptRoot)
  const outBase = resolve(root, flags.out ?? DEFAULT_OUT)
  const label = flags.label ?? 'baseline'
  const workflow = flags.workflow
  const rawRuns = flags.run
  if (!workflow || !['CI', 'Regression', 'Release'].includes(workflow)) {
    throw new Error('--workflow 必须是 CI、Regression 或 Release')
  }
  if (!rawRuns) throw new Error('缺少 --run（逗号分隔的 run id）')
  const slug = parseRepoSlug(root)
  const ciFile = join(outBase, label, 'ci.json')
  const store = loadJson(ciFile, {
    label,
    generatedAt: null,
    workflows: {},
  })
  store.generatedAt = new Date().toISOString()
  const bucket = (store.workflows[workflow] ??= {
    reproduce: `node scripts/bench.mjs import-ci --workflow ${workflow} --run <ids> --label ${label}`,
    runs: {},
  })
  for (const runId of String(rawRuns)
    .split(',')
    .map((value) => value.trim())
    .filter(Boolean)) {
    const normalized = normalizeRun(root, slug, workflow, runId)
    bucket.runs[runId] = normalized
    console.log(
      `▶ ${workflow} run ${runId}：${normalized.conclusion}，墙钟 ${normalized.wallSeconds}s，排队 ${normalized.queueSeconds}s，Runner 累计 ${normalized.runnerSeconds}s`,
    )
  }
  writeJson(ciFile, store)
  console.log(`原始结果：${ciFile}`)
  return 0
}

function numbersFor(runs, pick) {
  return (runs ?? [])
    .filter((run) => run.ok)
    .map((run) => pick(run))
    .filter((value) => Number.isFinite(value))
}

function summarize(values) {
  if (values.length === 0) return null
  const sorted = [...values].sort((a, b) => a - b)
  const mid = Math.floor(sorted.length / 2)
  const median = sorted.length % 2 === 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2
  return {
    n: sorted.length,
    median: round(median / 1000, 1),
    min: round(sorted[0] / 1000, 1),
    max: round(sorted.at(-1) / 1000, 1),
  }
}

function sampleMetrics(runs, stepName, metricName) {
  const values = []
  for (const run of runs ?? []) {
    if (!run.ok) continue
    const step = run.steps?.find((item) => item.name === stepName)
    const value = step?.metrics?.[metricName]
    if (Number.isFinite(value)) values.push(value)
  }
  if (values.length === 0) return null
  const sorted = [...values].sort((a, b) => a - b)
  return { min: sorted[0], max: sorted.at(-1), median: sorted[Math.floor(sorted.length / 2)] }
}

function fmt(value, unit = 's') {
  return value === null || value === undefined ? '—' : `${value}${unit}`
}

function formatDelta(baseline, after) {
  if (baseline === null || after === null || baseline === undefined || after === undefined)
    return '—'
  if (baseline === 0) return '—'
  const pct = ((after - baseline) / baseline) * 100
  return `${pct <= 0 ? '−' : '+'}${Math.abs(pct).toFixed(1)}%`
}

function buildReport(dir, store, ciStore) {
  const lines = []
  lines.push('# 性能基准报告（#613 B01–B13）')
  lines.push('')
  const env = store?.env
  if (env) {
    lines.push('## 环境')
    lines.push('')
    lines.push(
      `- 提交：\`${env.commit || 'unknown'}\`（分支 \`${env.branch}\`，dirty=${env.dirty}）`,
    )
    lines.push(`- 工具：Node ${env.node} / npm ${env.npm} / ${env.java} / ${env.mvn}`)
    lines.push(`- 硬件：${env.cpu} × ${env.cpuCount}，内存 ${env.memoryGb} GB，${env.os}`)
    lines.push(`- 时区：${env.tz}`)
    lines.push(`- 采样时间：${env.capturedAt}`)
    lines.push('')
  }
  lines.push('## 本地场景')
  lines.push('')
  lines.push(
    '| 场景 | 说明 | 缓存状态 | 样本（成功/失败） | 基线中位 (s) | 基线极值 (s) | 复测中位 (s) | 变化 | 基线阶段中位 (s) | 测试数 | 范围 |',
  )
  lines.push('|---|---|---|---|---|---|---|---|---|---|---|')
  const extraScenarios = Object.keys(store?.scenarios ?? {})
    .filter((id) => !scenariosById.has(id))
    .map((id) => ({ id, title: id, scope: '', cacheState: '', reproduce: '' }))
  for (const scenario of [...scenarios, ...extraScenarios]) {
    if (scenario.kind === 'ci') continue
    const variants = store?.scenarios?.[scenario.id]?.variants ?? {}
    const baseline = variants.baseline
    const after = variants.after
    const sharedBaseline = scenario.sharesBaselineWith
      ? store?.scenarios?.[scenario.sharesBaselineWith]?.variants?.baseline
      : null
    const baselineRun = baseline ?? sharedBaseline
    const baselineLabel = baseline
      ? baseline
      : sharedBaseline
        ? `共用 ${scenario.sharesBaselineWith} 基线`
        : null
    const runs = baselineRun?.runs ?? []
    const okRuns = runs.filter((run) => run.ok)
    const failedRuns = runs.filter((run) => !run.ok)
    const stats = summarize(numbersFor(runs, (run) => run.wallMs))
    const afterStats = summarize(numbersFor(after?.runs, (run) => run.wallMs))
    const stepNames = [...new Set(okRuns.flatMap((run) => run.steps.map((step) => step.name)))]
    const stepText = stepNames
      .map((name) => {
        const values = numbersFor(
          okRuns,
          (run) => run.steps.find((step) => step.name === name)?.wallMs,
        )
        const s = summarize(values)
        return s ? `${name} ${s.median}s` : null
      })
      .filter(Boolean)
      .join('；')
    const testText = []
    for (const name of ['tests', 'webTests', 'mvnTests']) {
      for (const step of stepNames) {
        const metric = sampleMetrics(okRuns, step, name)
        if (metric) testText.push(`${name}≈${metric.median}`)
      }
    }
    const sampleText = baselineRun
      ? `${okRuns.length}/${failedRuns.length}${baselineLabel && sharedBaseline && !baseline ? '（共用）' : ''}`
      : '缺样'
    lines.push(
      `| ${scenario.id} ${scenario.title} | ${scenario.scope ?? ''} | ${scenario.cacheState ?? ''} | ${sampleText} | ${fmt(stats?.median)} | ${stats ? `${stats.min}–${stats.max}` : '—'} | ${fmt(afterStats?.median)} | ${formatDelta(stats?.median ?? null, afterStats?.median ?? null)} | ${stepText || '—'} | ${testText.join('，') || '—'} | ${scenario.reproduce ?? ''} |`,
    )
    const failed = [...runs].filter((run) => !run.ok)
    if (failed.length > 0) {
      lines.push('')
      lines.push(
        `> ${scenario.id} 失败样本（不计入成功统计）：${failed
          .map((run) => {
            const step = run.steps.find((item) => !item.ok)
            return `#${run.sample} ${run.error ?? `${step?.name ?? '?'} exit=${step?.exitCode ?? '?'}（日志 ${step?.log ?? '—'}）`}`
          })
          .join('；')}`,
      )
      lines.push('')
    }
  }
  lines.push('')
  lines.push('## CI 场景（GitHub Actions 运行记录）')
  lines.push('')
  if (!ciStore || Object.keys(ciStore.workflows ?? {}).length === 0) {
    lines.push('缺样：尚未导入 CI/Regression/Release 运行记录。')
  } else {
    for (const [workflow, bucket] of Object.entries(ciStore.workflows)) {
      const runs = Object.values(bucket.runs ?? {})
      if (runs.length === 0) continue
      lines.push(`### ${workflow}（${runs.length} 次运行）`)
      lines.push('')
      lines.push(
        '| Run | 事件/分支 | 提交 | 结论 | 墙钟 (s) | 排队 (s) | Runner 累计 (s) | Job 耗时 (s) |',
      )
      lines.push('|---|---|---|---|---|---|---|---|')
      for (const run of runs) {
        const jobText = run.jobs
          .filter((job) => job.durationSeconds !== null)
          .map((job) => `${job.name} ${job.durationSeconds}`)
          .join('；')
        lines.push(
          `| [${run.runId}](${run.url}) | ${run.event}/${run.branch} | ${String(run.headSha).slice(0, 10)} | ${run.conclusion} | ${fmt(run.wallSeconds)} | ${fmt(run.queueSeconds)} | ${fmt(run.runnerSeconds)} | ${jobText} |`,
        )
      }
      const wallMedian = medianOf(runs.map((run) => run.wallSeconds))
      const runnerMedian = medianOf(runs.map((run) => run.runnerSeconds))
      lines.push('')
      lines.push(`中位墙钟 ${fmt(wallMedian)}，中位 Runner 累计 ${fmt(runnerMedian)}。`)
      lines.push('')
    }
  }
  lines.push('')
  lines.push('> 统计口径：中位数/极值只统计成功样本，失败样本与缺样单列；时间单位为秒（s）。')
  lines.push('')
  return lines.join('\n')
}

function medianOf(values) {
  const numbers = values.filter((value) => Number.isFinite(value)).sort((a, b) => a - b)
  if (numbers.length === 0) return null
  const mid = Math.floor(numbers.length / 2)
  return round(numbers.length % 2 === 1 ? numbers[mid] : (numbers[mid - 1] + numbers[mid]) / 2, 1)
}

function commandReport(flags) {
  const dir = resolve(flags.dir ?? join(scriptRoot, DEFAULT_OUT, 'baseline'))
  const localFile = join(dir, 'local.json')
  const ciFile = join(dir, 'ci.json')
  const store = existsSync(localFile) ? loadJson(localFile, null) : null
  const ciStore = existsSync(ciFile) ? loadJson(ciFile, null) : null
  const markdown = buildReport(dir, store, ciStore)
  if (flags['md-out']) {
    const target = resolve(flags['md-out'])
    mkdirSync(dirname(target), { recursive: true })
    writeFileSync(target, markdown, 'utf8')
    console.log(`报告：${target}`)
  } else {
    process.stdout.write(markdown)
  }
  if (flags['json-out']) {
    const target = resolve(flags['json-out'])
    writeJson(target, {
      generatedAt: new Date().toISOString(),
      env: store?.env ?? null,
      scenarios: store?.scenarios ?? {},
      ci: ciStore?.workflows ?? {},
    })
    console.log(`原始结果：${target}`)
  }
  return 0
}

function commandList() {
  for (const scenario of scenarios) {
    console.log(`${scenario.id}\t${scenario.title}`)
    console.log(`  缓存：${scenario.cacheState ?? '—'}`)
    console.log(`  范围：${scenario.scope ?? '—'}`)
    console.log(`  复现：${scenario.reproduce ?? '—'}`)
    if (scenario.kind === 'ci') console.log('  类型：CI 运行记录（import-ci）')
  }
  return 0
}

function usage() {
  console.log(
    [
      '用法：',
      '  node scripts/bench.mjs list',
      '  node scripts/bench.mjs run <B01,...|all-local> [--runs N] [--variant baseline|after] [--label <name>] [--out <dir>] [--root <dir>] [--warmup N] [--resume] [--keep-isolated] [--scenario-file <json>] [--verbose]',
      '  node scripts/bench.mjs import-ci --workflow CI|Regression|Release --run <id,...> [--label <name>] [--out <dir>] [--root <dir>]',
      '  node scripts/bench.mjs report --dir <dir> [--md-out <file>] [--json-out <file>]',
    ].join('\n'),
  )
}

async function main() {
  const { positional, flags } = parseArgs(process.argv.slice(2))
  const command = positional[0]
  if (!command || command === '--help' || flags.help) {
    usage()
    return 0
  }
  if (command === 'list') return commandList()
  if (command === 'run') return commandRun(positional.slice(1), flags)
  if (command === 'import-ci') return commandImportCi(flags)
  if (command === 'report') return commandReport(flags)
  throw new Error(`未知子命令：${command}`)
}

main()
  .then((code) => {
    process.exitCode = code
  })
  .catch((error) => {
    console.error(`ERROR: ${error.message}`)
    process.exitCode = 1
  })
