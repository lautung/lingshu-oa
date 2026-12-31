#!/usr/bin/env node
// 演示/测试栈环境隔离与健康复用（#613 T08）。
//
// 用法：
//   node scripts/stack.mjs env --purpose integration|regression|dev [--root <dir>]
//   node scripts/stack.mjs ensure --purpose integration|regression [--scope all|services]
//        [--build|--no-build] [--timeout 300] [--root <dir>]
//   node scripts/stack.mjs health --purpose integration [--origin <url>] [--timeout 90] [--root <dir>]
//   node scripts/stack.mjs reset --purpose integration|regression --volumes [--root <dir>]
//
// 约定：
// - 共用 compose.yaml；integration/regression 按 worktree 派生项目名（lingshu-it-*/lingshu-reg-*）、
//   独立端口段、独立子网与卷，状态落在 .cache/stack/<purpose>.json（每个 worktree 独立）。
// - 开发栈（dev，项目名沿用目录名）与外部服务（STACK_EXTERNAL=1）不可被测试重置。
// - 指定了 COMPOSE_PROJECT_NAME（CI workflow 的 regression）时不改写端口/子网，保持既有 CI 行为。
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, realpathSync, writeFileSync } from 'node:fs'
import net from 'node:net'
import { basename, dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const scriptRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')

function parseArgs(argv) {
  const flags = {}
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index]
    if (!arg.startsWith('--')) continue
    const eq = arg.indexOf('=')
    if (eq > 0) {
      flags[arg.slice(2, eq)] = arg.slice(eq + 1)
    } else {
      const key = arg.slice(2)
      if (['build', 'no-build', 'volumes', 'json', 'help'].includes(key)) flags[key] = true
      else flags[key] = argv[++index]
    }
  }
  return flags
}

function sha256(text) {
  return createHash('sha256').update(text).digest('hex')
}

function sanitizeName(value) {
  const cleaned = value
    .toLowerCase()
    .replace(/[^a-z0-9_-]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 40)
  return cleaned || 'worktree'
}

function shellQuote(value) {
  return `'${String(value).replace(/'/g, `'\\''`)}'`
}

function defaultPorts() {
  return {
    mysql: Number(process.env.MYSQL_PORT || 3306),
    redis: Number(process.env.REDIS_PORT || 6379),
    s3: Number(process.env.S3_PORT || 9000),
    s3Console: Number(process.env.S3_CONSOLE_PORT || 9001),
    server: Number(process.env.SERVER_PORT || 8800),
    client: Number(process.env.CLIENT_PORT || 9530),
  }
}

function isPortFree(port) {
  return new Promise((resolvePromise) => {
    const server = net.createServer()
    server.once('error', () => resolvePromise(false))
    server.listen({ port, host: '0.0.0.0', exclusive: true }, () => {
      server.close(() => resolvePromise(true))
    })
  })
}

async function allocatePorts(seed) {
  const span = 2500
  let slot = parseInt(sha256(seed).slice(0, 4), 16) % span
  for (let attempt = 0; attempt < span; attempt += 1) {
    const base = 20000 + slot * 10
    const ports = [0, 1, 2, 3, 4, 5].map((offset) => base + offset)
    let free = true
    for (const port of ports) {
      if (!(await isPortFree(port))) {
        free = false
        break
      }
    }
    if (free) {
      return {
        mysql: ports[0],
        redis: ports[1],
        s3: ports[2],
        s3Console: ports[3],
        server: ports[4],
        client: ports[5],
      }
    }
    slot = (slot + 1) % span
  }
  throw new Error('无法分配可用的隔离端口段（已遍历全部候选段）')
}

function subnetFor(seed) {
  const octet = 20 + (parseInt(sha256(`${seed}:net`).slice(0, 4), 16) % 200)
  return { octet, subnet: `172.31.${octet}.0/24`, clientIp: `172.31.${octet}.10` }
}

function derivedExports(purpose, project, ports, netInfo) {
  const clientOrigin = `http://localhost:${ports.client}`
  return {
    STACK_PURPOSE: purpose,
    COMPOSE_PROJECT_NAME: project,
    MYSQL_PORT: String(ports.mysql),
    REDIS_PORT: String(ports.redis),
    S3_PORT: String(ports.s3),
    S3_CONSOLE_PORT: String(ports.s3Console),
    SERVER_PORT: String(ports.server),
    CLIENT_PORT: String(ports.client),
    DEMO_SUBNET: netInfo.subnet,
    DEMO_CLIENT_IP: netInfo.clientIp,
    DEMO_ORIGIN: clientOrigin,
    E2E_ORIGIN: `http://127.0.0.1:${ports.client}`,
    S3_PUBLIC_ENDPOINT: `http://localhost:${ports.s3}`,
    CSP_CONNECT_SRC: `http://localhost:${ports.s3}`,
    BASE_SNAPSHOT: `/tmp/lingshu-oa-base-snapshot-${project}`,
  }
}

function composeHash(root) {
  const hash = createHash('sha256')
  for (const file of ['compose.yaml', 'compose.override.yaml']) {
    const absolute = join(root, file)
    hash.update(file)
    hash.update(existsSync(absolute) ? readFileSync(absolute) : '')
  }
  return hash.digest('hex')
}

function realRoot(root) {
  try {
    return realpathSync(root)
  } catch {
    return resolve(root)
  }
}

async function resolveContext(root, purpose) {
  const absRoot = resolve(root)
  const real = realRoot(absRoot)
  if (purpose !== 'dev' && purpose !== 'integration' && purpose !== 'regression') {
    throw new Error(`未知 purpose：${purpose}（允许 dev / integration / regression）`)
  }
  if (process.env.STACK_EXTERNAL === '1') {
    return {
      purpose,
      external: true,
      root: absRoot,
      project: null,
      ports: null,
      env: { STACK_PURPOSE: purpose, STACK_EXTERNAL: '1' },
      demoOrigin: process.env.DEMO_ORIGIN || 'http://localhost:9530',
    }
  }
  const key = `${sanitizeName(basename(absRoot))}-${sha256(real).slice(0, 6)}`
  const derivedProject =
    purpose === 'integration' || purpose === 'regression'
      ? `lingshu-${purpose === 'integration' ? 'it' : 'reg'}-${key}`.slice(0, 63)
      : sanitizeName(basename(absRoot))
  // test-round.sh 会在开轮前 `eval "$(stack.mjs env ...)"` 导出派生项目名与端口；这种
  // 「覆盖值等于本 worktree 派生项目名」不是外部覆盖，仍走派生栈解析以加载状态文件并复用健康服务。
  if (process.env.COMPOSE_PROJECT_NAME && process.env.COMPOSE_PROJECT_NAME !== derivedProject) {
    const ports = defaultPorts()
    return {
      purpose,
      external: false,
      envOverridden: true,
      root: absRoot,
      project: process.env.COMPOSE_PROJECT_NAME,
      ports,
      state: null,
      composeHash: composeHash(absRoot),
      env: { STACK_PURPOSE: purpose, COMPOSE_PROJECT_NAME: process.env.COMPOSE_PROJECT_NAME },
      demoOrigin: process.env.DEMO_ORIGIN || `http://localhost:${ports.client}`,
    }
  }
  if (purpose === 'dev') {
    const project = derivedProject
    const ports = defaultPorts()
    const env = {
      STACK_PURPOSE: 'dev',
      COMPOSE_PROJECT_NAME: project,
    }
    return {
      purpose,
      external: false,
      derived: false,
      root: absRoot,
      project,
      ports,
      state: null,
      composeHash: composeHash(absRoot),
      env,
      demoOrigin: `http://localhost:${ports.client}`,
    }
  }
  const project = derivedProject
  const stateDir = join(absRoot, '.cache', 'stack')
  const statePath = join(stateDir, `${purpose}.json`)
  let state = null
  if (existsSync(statePath)) {
    try {
      const parsed = JSON.parse(readFileSync(statePath, 'utf8'))
      if (
        parsed.version === 1 &&
        parsed.root === real &&
        parsed.purpose === purpose &&
        parsed.project === project &&
        parsed.ports &&
        parsed.network
      ) {
        state = parsed
      }
    } catch {
      state = null
    }
  }
  if (!state) {
    const ports = await allocatePorts(`${purpose}:${real}`)
    const netInfo = subnetFor(`${purpose}:${real}`)
    state = { version: 1, root: real, purpose, project, ports, network: netInfo }
    mkdirSync(stateDir, { recursive: true })
    writeFileSync(
      statePath,
      `${JSON.stringify({ ...state, composeHash: composeHash(absRoot) }, null, 2)}\n`,
    )
  }
  const env = derivedExports(purpose, project, state.ports, state.network)
  return {
    purpose,
    external: false,
    derived: true,
    root: absRoot,
    project,
    ports: state.ports,
    network: state.network,
    state,
    statePath,
    composeHash: composeHash(absRoot),
    env,
    demoOrigin: env.DEMO_ORIGIN,
  }
}

function composeEnv(ctx, extra = {}) {
  const base = ctx.envOverridden ? { ...process.env } : { ...process.env, ...(ctx.env ?? {}) }
  if (ctx.project) base.COMPOSE_PROJECT_NAME = ctx.project
  return { ...base, ...extra }
}

function runDocker(ctx, args, { timeoutMs = 300000, capture = true } = {}) {
  const result = spawnSync('docker', args, {
    cwd: ctx.root,
    env: composeEnv(ctx),
    encoding: 'utf8',
    timeout: timeoutMs,
    stdio: capture ? ['ignore', 'pipe', 'pipe'] : ['ignore', 'inherit', 'inherit'],
  })
  return {
    status: result.status,
    signal: result.signal,
    timedOut: result.error?.code === 'ETIMEDOUT',
    stdout: capture ? (result.stdout ?? '') : '',
    stderr: capture ? (result.stderr ?? '') : '',
    error: result.error,
  }
}

function parseComposePs(stdout) {
  if (!stdout.trim()) return []
  try {
    const parsed = JSON.parse(stdout)
    if (Array.isArray(parsed)) return parsed
    if (parsed && Array.isArray(parsed.items)) return parsed.items
  } catch {
    // 可能是逐行 JSON（compose 旧版 --format json）
  }
  const entries = []
  for (const line of stdout.split('\n')) {
    const trimmed = line.trim()
    if (!trimmed) continue
    try {
      entries.push(JSON.parse(trimmed))
    } catch {
      // 忽略无法解析的行
    }
  }
  return entries
}

function stackReady(ctx, scope) {
  if (!ctx.state || ctx.state.composeHash !== ctx.composeHash) return false
  const ps = runDocker(ctx, ['compose', 'ps', '--all', '--format', 'json'], { timeoutMs: 20000 })
  if (ps.status !== 0) return false
  const entries = parseComposePs(ps.stdout)
  if (entries.length === 0) return false
  const byService = new Map()
  for (const entry of entries) {
    byService.set(entry.Service ?? entry.service ?? '', entry)
  }
  const stateOf = (entry) => String(entry.State ?? entry.state ?? '').toLowerCase()
  const healthOf = (entry) => String(entry.Health ?? entry.health ?? '').toLowerCase()
  const healthy = (service) => {
    const entry = byService.get(service)
    if (!entry) return false
    const state = stateOf(entry)
    const health = healthOf(entry)
    return state === 'running' && (health === '' || health === 'healthy')
  }
  const exitedOk = (service) => {
    const entry = byService.get(service)
    if (!entry) return false
    return stateOf(entry) === 'exited' && Number(entry.ExitCode ?? entry.exitcode ?? 0) === 0
  }
  const serverOk = healthy('lingshu-oa-server') && healthy('client')
  if (scope === 'services') return serverOk
  return (
    serverOk && healthy('mysql') && healthy('redis') && healthy('minio') && exitedOk('minio-init')
  )
}

function diagnostics(ctx) {
  if (ctx.external) {
    console.error(`外部服务：${ctx.demoOrigin}（不启动/不重置）`)
    return
  }
  console.error(`诊断：project=${ctx.project}`)
  const ps = runDocker(ctx, ['compose', 'ps', '--all'], { timeoutMs: 20000 })
  if (ps.stdout) console.error(ps.stdout.trim())
  for (const service of ['lingshu-oa-server', 'client']) {
    const logs = runDocker(ctx, ['compose', 'logs', '--tail=30', service], { timeoutMs: 20000 })
    if (logs.stdout || logs.stderr) {
      console.error(`--- ${service} 日志尾部 ---`)
      console.error(`${logs.stdout}${logs.stderr}`.trim())
    }
  }
}

async function commandEnv(flags) {
  const purpose = flags.purpose ?? 'integration'
  const root = flags.root ? resolve(flags.root) : scriptRoot
  const ctx = await resolveContext(root, purpose, flags)
  const lines = []
  if (flags.json) {
    console.log(
      JSON.stringify(
        { purpose, project: ctx.project, external: Boolean(ctx.external), env: ctx.env },
        null,
        2,
      ),
    )
    return 0
  }
  for (const [key, value] of Object.entries(ctx.env ?? {})) {
    lines.push(`export ${key}=${shellQuote(value)}`)
  }
  for (const line of lines) console.log(line)
  return 0
}

async function commandEnsure(flags) {
  const purpose = flags.purpose ?? 'integration'
  const root = flags.root ? resolve(flags.root) : scriptRoot
  const ctx = await resolveContext(root, purpose, flags)
  const scope = flags.scope ?? 'all'
  if (scope !== 'all' && scope !== 'services') throw new Error('--scope 必须是 all 或 services')
  if (ctx.external) {
    return commandHealth({ ...flags, purpose, root, origin: ctx.demoOrigin })
  }
  const timeoutSeconds = Number(flags.timeout ?? process.env.STACK_WAIT_TIMEOUT ?? 300)
  if (!flags.build && !flags['no-build'] && stackReady(ctx, scope)) {
    console.log(`stack reused（project=${ctx.project}, scope=${scope}）`)
    return 0
  }
  if (flags.build && stackReady(ctx, scope) && ctx.state?.composeHash === ctx.composeHash) {
    console.log(
      `stack reused（project=${ctx.project}, scope=${scope}，已健康且配置匹配，跳过重建）`,
    )
    return 0
  }
  const args = ['compose', 'up', '-d']
  if (flags['no-build']) args.push('--no-build')
  else if (flags.build) args.push('--build')
  args.push('--wait')
  if (scope === 'services') args.push('lingshu-oa-server', 'client')
  const result = runDocker(ctx, args, {
    timeoutMs: Math.max(1, timeoutSeconds) * 1000,
    capture: false,
  })
  if (result.error || result.status !== 0) {
    if (result.timedOut) {
      console.error(`stack up 超时（${timeoutSeconds}s）：project=${ctx.project}`)
    } else {
      console.error(
        `stack up 失败（${result.error?.message ?? `exit ${result.status}`}）：project=${ctx.project}`,
      )
    }
    diagnostics(ctx)
    return result.status && result.status !== 0 ? result.status : 1
  }
  if (ctx.statePath) {
    const state = {
      ...ctx.state,
      composeHash: ctx.composeHash,
      updatedAt: new Date().toISOString(),
    }
    writeFileSync(ctx.statePath, `${JSON.stringify(state, null, 2)}\n`)
  }
  console.log(
    `stack ready（project=${ctx.project}, scope=${scope}, client=${ctx.demoOrigin}${ctx.ports ? `, server=:${ctx.ports.server}` : ''}）`,
  )
  return 0
}

function sleep(ms) {
  return new Promise((resolvePromise) => setTimeout(resolvePromise, ms))
}

async function commandHealth(flags) {
  const purpose = flags.purpose ?? 'integration'
  const root = flags.root ? resolve(flags.root) : scriptRoot
  const ctx = await resolveContext(root, purpose, flags)
  const origin = (
    flags.origin ??
    ctx.demoOrigin ??
    process.env.DEMO_ORIGIN ??
    'http://localhost:9530'
  ).replace(/\/$/, '')
  const timeoutSeconds = Number(flags.timeout ?? 90)
  const deadline = Date.now() + timeoutSeconds * 1000
  let lastError = ''
  while (Date.now() < deadline) {
    try {
      const health = await fetch(`${origin}/dev-api/actuator/health`)
      const body = await health.text()
      if (health.ok && body.includes('"status":"UP"')) {
        const home = await fetch(`${origin}/`)
        if (home.ok) {
          console.log(`stack healthy（${origin}）`)
          return 0
        }
        lastError = `首页返回 ${home.status}`
      } else {
        lastError = `health 返回 ${health.status}`
      }
    } catch (error) {
      lastError = error.message
    }
    await sleep(500)
  }
  console.error(`stack health 超时（${timeoutSeconds}s）：${origin}；最后错误：${lastError}`)
  diagnostics(ctx)
  return 1
}

async function commandReset(flags) {
  const purpose = flags.purpose ?? 'integration'
  const root = flags.root ? resolve(flags.root) : scriptRoot
  const ctx = await resolveContext(root, purpose, flags)
  if (process.env.STACK_EXTERNAL === '1' || ctx.external) {
    console.error('拒绝重置：STACK_EXTERNAL=1 时外部服务不可被测试重置')
    return 1
  }
  if (purpose === 'dev') {
    console.error(
      '拒绝重置：dev 栈属于开发数据，测试不得清卷（请改用 integration/regression 用途）',
    )
    return 1
  }
  const project = process.env.COMPOSE_PROJECT_NAME || ctx.project
  const devProject = sanitizeName(basename(resolve(root)))
  if (project === devProject || project === 'dev') {
    console.error(`拒绝重置：项目 ${project} 属于开发栈（错误归属）`)
    return 1
  }
  const owned = /^lingshu-(it|reg)-[a-z0-9][a-z0-9_-]*$/.test(project) || project === 'regression'
  if (!owned) {
    console.error(
      `拒绝重置：项目 ${project} 不是本工程隔离测试栈（错误归属；期望 lingshu-it-*/lingshu-reg-* 或 CI 的 regression）`,
    )
    return 1
  }
  const args = ['compose', 'down']
  if (flags.volumes) args.push('--volumes')
  args.push('--remove-orphans')
  const result = runDocker(ctx, args, { timeoutMs: 180000, capture: false })
  if (result.error || result.status !== 0) {
    console.error(
      `重置失败：${result.error?.message ?? `exit ${result.status}`}（project=${project}）`,
    )
    return result.status && result.status !== 0 ? result.status : 1
  }
  console.log(`stack reset（project=${project}${flags.volumes ? ', volumes removed' : ''}）`)
  return 0
}

function usage() {
  console.log(
    [
      '用法：',
      '  node scripts/stack.mjs env --purpose integration|regression|dev [--root <dir>] [--json]',
      '  node scripts/stack.mjs ensure --purpose integration|regression [--scope all|services] [--build|--no-build] [--timeout 300] [--root <dir>]',
      '  node scripts/stack.mjs health --purpose integration [--origin <url>] [--timeout 90] [--root <dir>]',
      '  node scripts/stack.mjs reset --purpose integration|regression --volumes [--root <dir>]',
    ].join('\n'),
  )
}

async function main() {
  const [command, ...rest] = process.argv.slice(2)
  const flags = parseArgs(rest)
  if (!command || command === '--help' || flags.help) {
    usage()
    return 0
  }
  if (command === 'env') return commandEnv(flags)
  if (command === 'ensure') return commandEnsure(flags)
  if (command === 'health') return commandHealth(flags)
  if (command === 'reset') return commandReset(flags)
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
