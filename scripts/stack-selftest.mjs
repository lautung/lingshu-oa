#!/usr/bin/env node
// 隔离栈管理离线自测（#613 T08）：stub docker 验证按 worktree/用途派生项目名、端口与子网，
// 冷启动/健康复用/失健重起/配置变化，归属校验拒绝重置开发栈与外部服务，健康检查超时诊断。
import { spawn, spawnSync } from 'node:child_process'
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
const stackScript = join(repoRoot, 'scripts', 'stack.mjs')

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

function createSandbox() {
  const root = mkdtempSync(join(tmpdir(), 'stack-selftest-'))
  const repo = join(root, 'worktree')
  const binDir = join(root, 'bin')
  const dockerLog = join(root, 'docker.log')
  const envLog = join(root, 'docker-env.log')
  const psFile = join(root, 'ps.json')
  mkdirSync(repo, { recursive: true })
  writeFileSync(
    join(repo, 'compose.yaml'),
    'services:\n  postgres:\n    image: pgvector/pgvector:0.8.1-pg16\n',
    'utf8',
  )
  writeExecutable(
    join(binDir, 'docker'),
    `#!/usr/bin/env bash
printf 'docker %s\\n' "$*" >> "$STACK_STUB_LOG"
printf 'COMPOSE_PROJECT_NAME=%s\\n' "\${COMPOSE_PROJECT_NAME:-}" >> "$STACK_STUB_ENV_LOG"
if [ "$1" = "compose" ] && [ "$2" = "ps" ]; then
  if [ -f "$STACK_PS_FILE" ]; then cat "$STACK_PS_FILE"; fi
  exit 0
fi
exit "\${DOCKER_EXIT:-0}"
`,
  )
  return {
    root,
    repo,
    binDir,
    dockerLog,
    envLog,
    psFile,
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

const CLEAN_KEYS = [
  'STACK_PURPOSE',
  'STACK_EXTERNAL',
  'COMPOSE_PROJECT_NAME',
  'POSTGRES_PORT',
  'REDIS_PORT',
  'S3_PORT',
  'S3_CONSOLE_PORT',
  'SERVER_PORT',
  'CLIENT_PORT',
  'DEMO_SUBNET',
  'DEMO_CLIENT_IP',
  'DEMO_ORIGIN',
  'E2E_ORIGIN',
  'S3_PUBLIC_ENDPOINT',
  'CSP_CONNECT_SRC',
  'BASE_SNAPSHOT',
  'DOCKER_EXIT',
]

function runStack(sandbox, args, extraEnv = {}) {
  writeFileSync(sandbox.dockerLog, '', 'utf8')
  writeFileSync(sandbox.envLog, '', 'utf8')
  const env = { ...process.env }
  for (const key of CLEAN_KEYS) delete env[key]
  const result = spawnSync(process.execPath, [stackScript, ...args, '--root', sandbox.repo], {
    cwd: repoRoot,
    encoding: 'utf8',
    timeout: 30000,
    env: {
      ...env,
      PATH: `${sandbox.binDir}:${process.env.PATH}`,
      STACK_STUB_LOG: sandbox.dockerLog,
      STACK_STUB_ENV_LOG: sandbox.envLog,
      STACK_PS_FILE: sandbox.psFile,
      ...extraEnv,
    },
  })
  return {
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    dockerLog: readFileSync(sandbox.dockerLog, 'utf8'),
    envLog: readFileSync(sandbox.envLog, 'utf8'),
  }
}

function parseExports(stdout) {
  const values = {}
  for (const line of stdout.split('\n')) {
    const match = /^export ([A-Z0-9_]+)='(.*)'$/.exec(line.trim())
    if (match) values[match[1]] = match[2].replace(/'\\''/g, "'")
  }
  return values
}

function healthyPsJson() {
  const entry = (Service, extra = {}) => ({
    Service,
    State: 'running',
    Health: 'healthy',
    ...extra,
  })
  return JSON.stringify([
    entry('postgres'),
    entry('redis'),
    entry('minio'),
    { Service: 'minio-init', State: 'exited', ExitCode: 0 },
    entry('lingshu-oa-server'),
    { Service: 'client', State: 'running' },
  ])
}

function freePort() {
  let last = null
  for (let attempt = 0; attempt < 5; attempt += 1) {
    const result = spawnSync(
      process.execPath,
      [
        '-e',
        "const s=require('net').createServer();s.listen(0,'127.0.0.1',()=>{console.log(s.address().port);s.close()})",
      ],
      {
        encoding: 'utf8',
        // Nx 任务会注入 FORCE_COLOR，子进程 stdout 可能带 ANSI 颜色码；显式禁用颜色再解析端口。
        env: { ...process.env, FORCE_COLOR: '0', NO_COLOR: '1', NODE_DISABLE_COLORS: '1' },
      },
    )
    const value = (result.stdout ?? '').trim()
    if (result.status === 0 && /^\d+$/.test(value)) return Number(value)
    last = result
  }
  throw new Error(
    `无法分配空闲端口：status=${last?.status ?? 'null'} error=${last?.error?.message ?? ''} stderr=${(last?.stderr ?? '').trim()}`,
  )
}

const sandboxA = createSandbox()
const sandboxB = createSandbox()
const exported = {}
try {
  test('env 按 worktree 与用途派生项目名、端口、子网与快照目录', () => {
    const res = runStack(sandboxA, ['env', '--purpose', 'integration'])
    assert(res.status === 0, `env 应成功：${res.stderr}`)
    const values = parseExports(res.stdout)
    Object.assign(exported, values)
    assert(
      /^lingshu-it-/.test(values.COMPOSE_PROJECT_NAME),
      `项目名应为 lingshu-it-*：${values.COMPOSE_PROJECT_NAME}`,
    )
    assert(values.STACK_PURPOSE === 'integration', 'purpose 应为 integration')
    const ports = [
      'POSTGRES_PORT',
      'REDIS_PORT',
      'S3_PORT',
      'S3_CONSOLE_PORT',
      'SERVER_PORT',
      'CLIENT_PORT',
    ].map((key) => Number(values[key]))
    assert(
      ports.every((port) => port >= 20000 && port <= 45005),
      `隔离端口应在 20000-45005：${ports}`,
    )
    assert(new Set(ports).size === 6, `六个端口应互不重复：${ports}`)
    assert(ports[0] !== 5432 && ports[4] !== 8800 && ports[5] !== 9530, '不应复用开发栈默认端口')
    assert(
      values.DEMO_ORIGIN === `http://localhost:${ports[5]}`,
      `DEMO_ORIGIN 应对应 CLIENT_PORT：${values.DEMO_ORIGIN}`,
    )
    assert(values.E2E_ORIGIN === `http://127.0.0.1:${ports[5]}`, 'E2E_ORIGIN 应对应 CLIENT_PORT')
    assert(
      values.S3_PUBLIC_ENDPOINT === `http://localhost:${ports[2]}`,
      'S3_PUBLIC_ENDPOINT 应对应 S3_PORT',
    )
    assert(
      values.CSP_CONNECT_SRC === values.S3_PUBLIC_ENDPOINT,
      'CSP_CONNECT_SRC 应与 S3 公开端点一致',
    )
    assert(
      /^172\.31\.\d+\.0\/24$/.test(values.DEMO_SUBNET),
      `子网格式应正确：${values.DEMO_SUBNET}`,
    )
    assert(values.DEMO_SUBNET !== '172.31.250.0/24', '隔离栈不应使用开发默认子网')
    assert(
      values.DEMO_CLIENT_IP.endsWith('.10'),
      `固定 client IP 应以 .10 结尾：${values.DEMO_CLIENT_IP}`,
    )
    assert(values.BASE_SNAPSHOT.includes(values.COMPOSE_PROJECT_NAME), '快照目录应按项目隔离')
    const again = parseExports(runStack(sandboxA, ['env', '--purpose', 'integration']).stdout)
    assert(again.COMPOSE_PROJECT_NAME === values.COMPOSE_PROJECT_NAME, '重复调用项目名应稳定')
    assert(
      again.POSTGRES_PORT === values.POSTGRES_PORT && again.CLIENT_PORT === values.CLIENT_PORT,
      '重复调用端口应稳定（状态文件 .cache/stack）',
    )
    assert(existsSync(join(sandboxA.repo, '.cache/stack/integration.json')), '应写入工作区状态文件')
  })

  test('并行 worktree 与不同用途互相隔离（项目/端口/子网不同）', () => {
    const other = parseExports(runStack(sandboxB, ['env', '--purpose', 'integration']).stdout)
    assert(other.COMPOSE_PROJECT_NAME !== exported.COMPOSE_PROJECT_NAME, '不同 worktree 项目名不同')
    assert(other.POSTGRES_PORT !== exported.POSTGRES_PORT, '不同 worktree 端口段不同')
    assert(other.DEMO_SUBNET !== exported.DEMO_SUBNET, '不同 worktree 子网不同')
    const regression = parseExports(runStack(sandboxA, ['env', '--purpose', 'regression']).stdout)
    assert(
      /^lingshu-reg-/.test(regression.COMPOSE_PROJECT_NAME),
      `regression 项目名应为 lingshu-reg-*：${regression.COMPOSE_PROJECT_NAME}`,
    )
    assert(regression.CLIENT_PORT !== exported.CLIENT_PORT, 'regression 与 integration 端口应不同')
  })

  test('ensure 冷启动：按隔离项目执行 compose up --build --wait', () => {
    const res = runStack(sandboxA, [
      'ensure',
      '--purpose',
      'integration',
      '--scope',
      'all',
      '--build',
    ])
    assert(res.status === 0, `冷启动 ensure 应成功：${res.stderr}\n${res.stdout}`)
    assert(
      res.dockerLog.includes('docker compose up -d --build --wait'),
      `应执行 up --build --wait：${res.dockerLog}`,
    )
    assert(
      res.envLog.includes(`COMPOSE_PROJECT_NAME=${exported.COMPOSE_PROJECT_NAME}`),
      'compose 应带隔离项目名',
    )
    assert(res.stdout.includes('stack ready'), '应输出就绪信息')
    assert(!res.stdout.includes('stack reused'), '冷启动不应报告复用')
  })

  test('ensure 二次复用：健康且配置匹配时不重建容器', () => {
    writeFileSync(sandboxA.psFile, healthyPsJson(), 'utf8')
    const res = runStack(sandboxA, [
      'ensure',
      '--purpose',
      'integration',
      '--scope',
      'all',
      '--build',
    ])
    assert(res.status === 0, `复用 ensure 应成功：${res.stderr}`)
    assert(res.stdout.includes('stack reused'), `应报告复用：${res.stdout}`)
    assert(!/compose up/.test(res.dockerLog), `健康且配置匹配时不应 compose up：${res.dockerLog}`)
  })

  test('ensure 在导出派生 COMPOSE_PROJECT_NAME 后仍复用健康栈（test-round.sh eval 场景）', () => {
    writeFileSync(sandboxA.psFile, healthyPsJson(), 'utf8')
    const res = runStack(
      sandboxA,
      ['ensure', '--purpose', 'integration', '--scope', 'services', '--build'],
      {
        COMPOSE_PROJECT_NAME: exported.COMPOSE_PROJECT_NAME,
        DEMO_ORIGIN: exported.DEMO_ORIGIN,
      },
    )
    assert(res.status === 0, `导出派生项目名后 ensure 应成功：${res.stderr}`)
    assert(res.stdout.includes('stack reused'), `应报告复用：${res.stdout}`)
    assert(!/compose up/.test(res.dockerLog), `不应 compose up：${res.dockerLog}`)
  })

  test('ensure 失健：postgres 非 healthy 时重新 up', () => {
    const entries = JSON.parse(healthyPsJson())
    entries.find((item) => item.Service === 'postgres').Health = 'unhealthy'
    writeFileSync(sandboxA.psFile, JSON.stringify(entries), 'utf8')
    const res = runStack(sandboxA, [
      'ensure',
      '--purpose',
      'integration',
      '--scope',
      'all',
      '--build',
    ])
    assert(res.status === 0, `失健 ensure 应成功：${res.stderr}`)
    assert(
      res.dockerLog.includes('docker compose up -d --build --wait'),
      `失健应重新 up：${res.dockerLog}`,
    )
  })

  test('ensure 失健：检测到 unhealthy 后重新 up', () => {
    const entries = JSON.parse(healthyPsJson())
    entries.find((item) => item.Service === 'lingshu-oa-server').Health = 'unhealthy'
    writeFileSync(sandboxA.psFile, JSON.stringify(entries), 'utf8')
    const res = runStack(sandboxA, [
      'ensure',
      '--purpose',
      'integration',
      '--scope',
      'all',
      '--build',
    ])
    assert(res.status === 0, `失健 ensure 应成功：${res.stderr}`)
    assert(
      res.dockerLog.includes('docker compose up -d --build --wait'),
      `失健应重新 up：${res.dockerLog}`,
    )
  })

  test('ensure 配置变化：compose 文件变化使复用失效', () => {
    writeFileSync(sandboxA.psFile, healthyPsJson(), 'utf8')
    writeFileSync(
      join(sandboxA.repo, 'compose.yaml'),
      'services:\n  postgres:\n    image: pgvector/pgvector:0.7.0-pg16\n',
      'utf8',
    )
    const res = runStack(sandboxA, [
      'ensure',
      '--purpose',
      'integration',
      '--scope',
      'services',
      '--build',
    ])
    assert(res.status === 0, `配置变化 ensure 应成功：${res.stderr}`)
    assert(
      res.dockerLog.includes('docker compose up -d --build --wait lingshu-oa-server client'),
      `services 范围应只拉起业务服务：${res.dockerLog}`,
    )
  })

  test('ensure --no-build 透传 --no-build', () => {
    writeFileSync(
      join(sandboxA.repo, 'compose.yaml'),
      'services:\n  postgres:\n    image: pgvector/pgvector:0.8.1-pg16\n',
      'utf8',
    )
    rmSync(sandboxA.psFile, { force: true })
    const res = runStack(sandboxA, [
      'ensure',
      '--purpose',
      'integration',
      '--scope',
      'all',
      '--no-build',
    ])
    assert(res.status === 0, `--no-build ensure 应成功：${res.stderr}`)
    assert(
      res.dockerLog.includes('docker compose up -d --no-build --wait'),
      `应带 --no-build：${res.dockerLog}`,
    )
  })

  test('ensure 失败：非零退出并输出诊断（ps 与日志尾部）', () => {
    rmSync(sandboxA.psFile, { force: true })
    const res = runStack(
      sandboxA,
      ['ensure', '--purpose', 'integration', '--scope', 'all', '--build'],
      { DOCKER_EXIT: '2' },
    )
    assert(res.status !== 0, `up 失败应非零退出，实际 ${res.status}`)
    assert(res.stderr.includes('诊断：project='), `应输出诊断：${res.stderr}`)
    assert(
      res.dockerLog.includes('docker compose logs --tail=30 lingshu-oa-server'),
      `诊断应抓取日志：${res.dockerLog}`,
    )
  })

  test('reset 归属校验：拒绝开发栈、dev 用途、外部服务与未知项目', () => {
    const devName = 'worktree'
    const cases = [
      {
        name: '开发栈项目名',
        args: ['reset', '--purpose', 'integration', '--volumes'],
        env: { COMPOSE_PROJECT_NAME: devName },
      },
      { name: 'dev 用途', args: ['reset', '--purpose', 'dev', '--volumes'], env: {} },
      {
        name: '外部服务',
        args: ['reset', '--purpose', 'integration', '--volumes'],
        env: { STACK_EXTERNAL: '1' },
      },
      {
        name: '未知项目',
        args: ['reset', '--purpose', 'integration', '--volumes'],
        env: { COMPOSE_PROJECT_NAME: 'random-project' },
      },
    ]
    for (const item of cases) {
      const res = runStack(sandboxA, item.args, item.env)
      assert(res.status !== 0, `${item.name} 应拒绝重置，实际 ${res.status}`)
      assert(res.stderr.includes('拒绝重置'), `${item.name} 应说明拒绝原因：${res.stderr}`)
      assert(
        !/compose down/.test(res.dockerLog),
        `${item.name} 不应执行 compose down：${res.dockerLog}`,
      )
    }
  })

  test('reset 允许本工程隔离测试栈与 CI regression 项目', () => {
    for (const extra of [{}, { COMPOSE_PROJECT_NAME: 'regression' }]) {
      const res = runStack(sandboxA, ['reset', '--purpose', 'integration', '--volumes'], extra)
      assert(res.status === 0, `合法归属应允许重置：${res.stderr}`)
      assert(
        res.dockerLog.includes('docker compose down --volumes --remove-orphans'),
        `应按隔离项目 down --volumes：${res.dockerLog}`,
      )
    }
  })

  test('health 成功：入口返回 UP 与首页 200 即报告健康', () => {
    const port = freePort()
    const server = spawn(
      process.execPath,
      [
        '-e',
        `require('http').createServer((req,res)=>{if(req.url==='/dev-api/actuator/health'){res.writeHead(200,{'content-type':'application/json'});res.end('{"status":"UP"}')}else{res.writeHead(200);res.end('ok')}}).listen(${port},'127.0.0.1')`,
      ],
      { stdio: 'ignore', detached: true },
    )
    try {
      const res = runStack(sandboxA, [
        'health',
        '--purpose',
        'integration',
        '--origin',
        `http://127.0.0.1:${port}`,
        '--timeout',
        '5',
      ])
      assert(res.status === 0, `health 应成功：${res.stderr}`)
      assert(res.stdout.includes('stack healthy'), `应输出 healthy：${res.stdout}`)
    } finally {
      try {
        process.kill(-server.pid, 'SIGTERM')
      } catch {
        // 已退出
      }
    }
  })

  test('health 超时：诊断包含 compose ps 与日志尾部', () => {
    const port = freePort()
    const res = runStack(sandboxA, [
      'health',
      '--purpose',
      'integration',
      '--origin',
      `http://127.0.0.1:${port}`,
      '--timeout',
      '1',
    ])
    assert(res.status !== 0, `不可达入口应超时失败，实际 ${res.status}`)
    assert(res.stderr.includes('超时'), `应说明超时：${res.stderr}`)
    assert(res.stderr.includes('诊断：project='), `应输出诊断：${res.stderr}`)
    assert(
      res.dockerLog.includes('docker compose ps --all'),
      `诊断应查看容器状态：${res.dockerLog}`,
    )
    assert(
      res.dockerLog.includes('docker compose logs --tail=30 lingshu-oa-server'),
      `诊断应抓取日志：${res.dockerLog}`,
    )
  })

  test('STACK_EXTERNAL=1：不启动/不重置 compose，ensure 只做健康检查', () => {
    const envRes = runStack(sandboxA, ['env', '--purpose', 'integration'], { STACK_EXTERNAL: '1' })
    const values = parseExports(envRes.stdout)
    assert(values.STACK_EXTERNAL === '1', `应导出 STACK_EXTERNAL：${envRes.stdout}`)
    const port = freePort()
    const res = runStack(sandboxA, ['ensure', '--purpose', 'integration', '--timeout', '1'], {
      STACK_EXTERNAL: '1',
      DEMO_ORIGIN: `http://127.0.0.1:${port}`,
    })
    assert(res.status !== 0, '外部服务不可达应失败')
    assert(res.dockerLog.trim() === '', `外部服务不应触碰 docker compose：${res.dockerLog}`)
  })
} finally {
  sandboxA.cleanup()
  sandboxB.cleanup()
}

if (failures.length > 0) {
  console.error('栈隔离自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`stack self-test ok (${passed} cases)`)
