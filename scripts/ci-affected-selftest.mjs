#!/usr/bin/env node
// CI affected 观察离线自测（#613 T15）：在临时 Git 仓库 + 本地 bare origin 上验证
// PR 共同祖先基准、push 上次成功提交（本地 HTTP stub GitHub API）与 event.before 回退、
// 基准缺失/无法分类/非 git 目录回退全量，输出 JSON 与 GITHUB_OUTPUT 紧凑单行格式，
// 且任何情况都退出 0（不阻断门禁）。
import { spawn, spawnSync } from 'node:child_process'
import { createServer } from 'node:http'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const affectedScript = join(repoRoot, 'scripts', 'ci-affected.mjs')

const cleanEnv = { ...process.env }
for (const key of [
  'GITHUB_EVENT_NAME',
  'GITHUB_BASE_REF',
  'GITHUB_REF_NAME',
  'GITHUB_SHA',
  'GITHUB_BEFORE',
  'GITHUB_TOKEN',
  'GITHUB_REPOSITORY',
  'GITHUB_API_URL',
  'GITHUB_OUTPUT',
  'CI_AFFECTED_JSON',
  'GIT_DIR',
  'GIT_WORK_TREE',
  'GIT_INDEX_FILE',
]) {
  delete cleanEnv[key]
}
cleanEnv.GIT_CONFIG_GLOBAL = '/dev/null'
cleanEnv.GIT_CONFIG_SYSTEM = '/dev/null'
cleanEnv.GIT_TERMINAL_PROMPT = '0'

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

async function testAsync(name, fn) {
  try {
    await fn()
    passed += 1
  } catch (error) {
    failures.push(`✗ ${name}：${error.message}`)
  }
}

function assert(condition, message) {
  if (!condition) throw new Error(message)
}

function write(root, rel, content = 'x\n') {
  const target = join(root, rel)
  mkdirSync(dirname(target), { recursive: true })
  writeFileSync(target, content)
}

function git(cwd, args) {
  const result = spawnSync('git', args, { cwd, env: cleanEnv, encoding: 'utf8' })
  if (result.status !== 0) {
    throw new Error(`git ${args.join(' ')} 失败：${result.stderr || result.stdout}`)
  }
  return (result.stdout ?? '').trim()
}

function seedFiles(root) {
  for (const file of [
    'package.json',
    'package-lock.json',
    'nx.json',
    '.nvmrc',
    'Makefile',
    'docs/guide.md',
    'scripts/test-round.sh',
    'web/src/components/Foo.vue',
    'server/lingshu-oa-expense/src/main/java/repository/ExpenseRepo.java',
    'server/lingshu-oa-expense/src/test/java/ExpenseRepoTest.java',
  ]) {
    write(root, file)
  }
  write(
    root,
    'server/pom.xml',
    '<project><modules><module>lingshu-oa-common</module><module>lingshu-oa-expense</module><module>lingshu-oa-server</module></modules></project>\n',
  )
  write(root, 'server/lingshu-oa-common/pom.xml', '<project></project>\n')
  write(
    root,
    'server/lingshu-oa-expense/pom.xml',
    '<project><dependencies><dependency><artifactId>lingshu-oa-common</artifactId></dependency></dependencies></project>\n',
  )
  write(
    root,
    'server/lingshu-oa-server/pom.xml',
    '<project><dependencies><dependency><artifactId>lingshu-oa-expense</artifactId></dependency></dependencies></project>\n',
  )
}

function createRepo() {
  const base = mkdtempSync(join(tmpdir(), 'ci-affected-selftest-'))
  const origin = join(base, 'origin.git')
  const seed = join(base, 'seed')
  const work = join(base, 'work')
  mkdirSync(origin, { recursive: true })
  mkdirSync(seed, { recursive: true })
  git(origin, ['init', '--bare', '-q', '-b', 'dev'])
  seedFiles(seed)
  git(seed, ['init', '-q', '-b', 'dev'])
  git(seed, ['config', 'user.email', 'ci-affected@example.invalid'])
  git(seed, ['config', 'user.name', 'ci affected selftest'])
  git(seed, ['add', '-A'])
  git(seed, ['commit', '-qm', 'init'])
  git(seed, ['remote', 'add', 'origin', origin])
  git(seed, ['push', '-q', 'origin', 'dev'])
  const devSha = git(seed, ['rev-parse', 'dev'])
  git(base, ['clone', '-q', origin, work])
  git(work, ['config', 'user.email', 'ci-affected@example.invalid'])
  git(work, ['config', 'user.name', 'ci affected selftest'])
  git(work, ['checkout', '-q', '-b', 'feat'])
  return {
    base,
    work,
    devSha,
    cleanup() {
      rmSync(base, { recursive: true, force: true })
    },
  }
}

function commitChange(repo, rel, content) {
  write(repo.work, rel, content)
  git(repo.work, ['add', '-A'])
  git(repo.work, ['commit', '-qm', `change ${rel}`])
}

function runAffected(repo, args = [], env = {}) {
  const planPath = join(repo.base, 'plan.json')
  const ghOut = join(repo.base, 'gh-output.txt')
  writeFileSync(ghOut, '')
  const result = spawnSync(
    process.execPath,
    [
      affectedScript,
      '--root',
      repo.work,
      '--out',
      planPath,
      '--github-output',
      'affected',
      ...args,
    ],
    {
      cwd: repoRoot,
      encoding: 'utf8',
      timeout: 30000,
      env: { ...cleanEnv, GITHUB_OUTPUT: ghOut, ...env },
    },
  )
  const plan = parseJson(readFileSync(planPath, 'utf8'))
  return {
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
    plan,
    ghOut: readFileSync(ghOut, 'utf8'),
  }
}

function parseJson(text) {
  try {
    return JSON.parse(text)
  } catch {
    return null
  }
}

function runAffectedAsync(repo, args = [], env = {}) {
  const planPath = join(repo.base, 'plan.json')
  const ghOut = join(repo.base, 'gh-output.txt')
  writeFileSync(ghOut, '')
  return new Promise((resolvePromise, rejectPromise) => {
    const child = spawn(
      process.execPath,
      [
        affectedScript,
        '--root',
        repo.work,
        '--out',
        planPath,
        '--github-output',
        'affected',
        ...args,
      ],
      {
        cwd: repoRoot,
        timeout: 30000,
        env: { ...cleanEnv, GITHUB_OUTPUT: ghOut, ...env },
        stdio: ['ignore', 'pipe', 'pipe'],
      },
    )
    let stdout = ''
    let stderr = ''
    child.stdout.on('data', (chunk) => {
      stdout += chunk
    })
    child.stderr.on('data', (chunk) => {
      stderr += chunk
    })
    child.on('error', rejectPromise)
    child.on('close', (status) => {
      resolvePromise({
        status,
        stdout,
        stderr,
        plan: parseJson(readFileSync(planPath, 'utf8')),
        ghOut: readFileSync(ghOut, 'utf8'),
      })
    })
  })
}

test('PR：目标分支共同祖先 → 选择受影响项目并标记观察模式', () => {
  const repo = createRepo()
  try {
    commitChange(repo, 'web/src/components/Foo.vue', 'changed\n')
    const res = runAffected(repo, ['--event', 'pull_request', '--base-ref', 'dev'])
    assert(res.status === 0, `ci-affected 应退出 0：${res.stderr}`)
    assert(res.plan?.observe === true, '应标记 observe=true')
    assert(res.plan?.mode === 'affected', `应为 affected：${res.plan?.mode}`)
    assert(res.plan?.projects?.join(',') === 'web', `应选 web：${res.plan?.projects}`)
    assert(res.plan?.base === repo.devSha, `基准应为 dev 共同祖先：${res.plan?.base}`)
    assert(
      String(res.plan?.baseSource).includes('merge-base'),
      `应记录基准来源：${res.plan?.baseSource}`,
    )
    assert(res.plan?.fullGateExecuted === true, '观察模式仍执行完整门禁')
    assert(res.ghOut.startsWith('affected='), `应写入 GITHUB_OUTPUT：${res.ghOut.slice(0, 80)}`)
    const line = res.ghOut.split('\n')[0].slice('affected='.length)
    assert(!line.includes('\n'), 'GITHUB_OUTPUT 值必须是单行紧凑 JSON')
    assert(JSON.parse(line).mode === 'affected', 'GITHUB_OUTPUT 中的 JSON 应可解析')
  } finally {
    repo.cleanup()
  }
})

test('push：无 API 结果时回退 event.before 作为基准', () => {
  const repo = createRepo()
  try {
    commitChange(
      repo,
      'server/lingshu-oa-expense/src/main/java/repository/ExpenseRepo.java',
      'changed\n',
    )
    const res = runAffected(repo, ['--event', 'push'], {
      GITHUB_BEFORE: repo.devSha,
      GITHUB_REF_NAME: 'feat',
      GITHUB_SHA: git(repo.work, ['rev-parse', 'HEAD']),
    })
    assert(res.status === 0, `应退出 0：${res.stderr}`)
    assert(res.plan?.mode === 'affected', `应为 affected：${res.plan?.mode} ${res.plan?.reason}`)
    assert(res.plan?.projects?.includes('server'), `应选 server：${res.plan?.projects}`)
    assert(res.plan?.base === repo.devSha, '基准应为 event.before')
    assert(
      String(res.plan?.baseSource).includes('event.before'),
      `应记录来源：${res.plan?.baseSource}`,
    )
  } finally {
    repo.cleanup()
  }
})

await testAsync('push：命中 GitHub API 上次同分支成功提交作为基准', async () => {
  const repo = createRepo()
  const requests = []
  let server = null
  try {
    commitChange(repo, 'web/src/components/Foo.vue', 'changed\n')
    const headSha = git(repo.work, ['rev-parse', 'HEAD'])
    server = createServer((req, res) => {
      requests.push({ url: req.url, auth: req.headers.authorization })
      res.writeHead(200, { 'content-type': 'application/json' })
      res.end(
        JSON.stringify({
          workflow_runs: [{ head_sha: headSha }, { head_sha: repo.devSha }],
        }),
      )
    })
    await new Promise((resolvePromise) => server.listen(0, '127.0.0.1', resolvePromise))
    const port = server.address().port
    const res = await runAffectedAsync(repo, ['--event', 'push'], {
      GITHUB_API_URL: `http://127.0.0.1:${port}`,
      GITHUB_TOKEN: 'test-token',
      GITHUB_REPOSITORY: 'acme/demo',
      GITHUB_REF_NAME: 'feat',
      GITHUB_SHA: headSha,
    })
    assert(res.status === 0, `应退出 0：${res.stderr}`)
    assert(res.plan?.mode === 'affected', `应为 affected：${res.plan?.mode} ${res.plan?.reason}`)
    assert(res.plan?.projects?.join(',') === 'web', `应选 web：${res.plan?.projects}`)
    assert(res.plan?.base === repo.devSha, `基准应为上次成功提交：${res.plan?.base}`)
    assert(
      res.plan?.baseSource === '上次同分支成功验证提交',
      `应记录上次成功提交来源：${res.plan?.baseSource}`,
    )
    assert(requests.length === 1, `应请求一次 GitHub API：${requests.length}`)
    assert(
      requests[0].url.includes('/repos/acme/demo/actions/workflows/ci.yml/runs'),
      `请求路径应指向 ci.yml runs：${requests[0].url}`,
    )
    assert(
      requests[0].url.includes('branch=feat') && requests[0].url.includes('status=success'),
      `请求应带分支与成功过滤：${requests[0].url}`,
    )
    assert(requests[0].auth === 'Bearer test-token', `应带 Bearer token：${requests[0].auth}`)
  } finally {
    if (server) {
      await new Promise((resolvePromise) => {
        server.close(() => resolvePromise())
        server.closeAllConnections?.()
      })
    }
    repo.cleanup()
  }
})

test('push 首次/无基准 → 回退全量并说明原因', () => {
  const repo = createRepo()
  try {
    commitChange(repo, 'web/src/components/Foo.vue', 'changed\n')
    const res = runAffected(repo, ['--event', 'push'], {
      GITHUB_REF_NAME: 'feat',
      GITHUB_SHA: git(repo.work, ['rev-parse', 'HEAD']),
    })
    assert(res.status === 0, `应退出 0：${res.stderr}`)
    assert(res.plan?.mode === 'full', `应回退全量：${res.plan?.mode}`)
    assert(String(res.plan?.reason).includes('基准缺失'), `应说明基准缺失：${res.plan?.reason}`)
    assert(res.plan?.observe === true && res.plan?.fullGateExecuted === true, '仍为观察模式')
  } finally {
    repo.cleanup()
  }
})

test('无法分类路径 → 回退全量（观察不缩范围）', () => {
  const repo = createRepo()
  try {
    commitChange(repo, 'weird/unknown.bin', 'binary\n')
    const res = runAffected(repo, ['--event', 'pull_request', '--base-ref', 'dev'])
    assert(res.status === 0, `应退出 0：${res.stderr}`)
    assert(res.plan?.mode === 'full', `应回退全量：${res.plan?.mode}`)
    assert(String(res.plan?.reason).includes('无法分类'), `应说明无法分类：${res.plan?.reason}`)
  } finally {
    repo.cleanup()
  }
})

test('非 git 目录/检测失败 → 回退全量且不阻断（退出 0）', () => {
  const dir = mkdtempSync(join(tmpdir(), 'ci-affected-nogit-'))
  try {
    const out = join(dir, 'plan.json')
    const result = spawnSync(
      process.execPath,
      [affectedScript, '--root', dir, '--event', 'pull_request', '--base-ref', 'dev', '--out', out],
      { cwd: repoRoot, encoding: 'utf8', timeout: 30000, env: { ...cleanEnv } },
    )
    assert(
      result.status === 0,
      `检测失败也必须退出 0（观察模式不阻断）：${result.status}\n${result.stderr}`,
    )
    const plan = JSON.parse(readFileSync(out, 'utf8'))
    assert(plan.mode === 'full', `应回退全量：${plan.mode}`)
    assert(plan.observe === true, '应标记 observe=true')
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('workflow_dispatch 无基准 → 回退全量', () => {
  const repo = createRepo()
  try {
    const res = runAffected(repo, ['--event', 'workflow_dispatch'])
    assert(res.status === 0, `应退出 0：${res.stderr}`)
    assert(res.plan?.mode === 'full', `应回退全量：${res.plan?.mode}`)
  } finally {
    repo.cleanup()
  }
})

if (failures.length > 0) {
  console.error('CI affected 自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`ci affected self-test ok (${passed} cases)`)
