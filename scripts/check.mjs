#!/usr/bin/env node
// 快速验证：按改动路径选择受影响项目/任务，范围不确定时保守回退全量（#613 T06）。
//
// 用法：
//   node scripts/check.mjs                 # 本地：比较 dev/origin/dev 共同祖先（含暂存/未暂存/未跟踪/删除/重命名）并执行
//   node scripts/check.mjs --dry-run       # 只打印选择结果，不执行
//   node scripts/check.mjs --json --dry-run
//   node scripts/check.mjs --base <ref>    # 指定基准（PR 传目标分支共同祖先；push 传上次成功提交）
//   node scripts/check.mjs --staged        # 只看暂存区（钩子语义）
//   node scripts/check.mjs --root <dir>    # 对指定仓库目录判定（自测/CI 观察）
//
// 回退全量的条件：非 git 仓库、浅历史、首次运行/基准缺失、merge-base 失败、git diff 失败、
// 或存在无法分类的路径。verify 始终是完整门禁（不缩减 PR 检查）。
import { spawnSync } from 'node:child_process'
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { dirname, join, resolve, sep } from 'node:path'
import { fileURLToPath } from 'node:url'

const scriptRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')

const ROOT_FULL_FILES = new Set(['nx.json', 'package.json', 'package-lock.json', '.nvmrc'])
const PUBLIC_MODULES = new Set([
  'lingshu-oa-common',
  'lingshu-oa-model',
  'lingshu-oa-framework',
  'lingshu-oa-security',
])
const CROSS_END_MODULES = new Set(['lingshu-oa-security', 'lingshu-oa-auth'])
const CONTAINER_FILES = new Set(['.dockerignore', '.env.example'])
const DOC_OR_META_PREFIXES = ['.agents/', '.claude/', '.cursor/']
const DOC_OR_META_FILES = new Set([
  '.editorconfig',
  '.gitignore',
  'CHANGELOG.md',
  'CODE_OF_CONDUCT.md',
  'CONTRIBUTING.md',
  'GLOSSARY.md',
  'LICENSE',
  'README.md',
  'SECURITY.md',
  'skills-lock.json',
])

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
      if (['dry-run', 'json', 'staged', 'verbose', 'help'].includes(key)) {
        flags[key] = true
      } else {
        const value = argv[++index]
        if (value === undefined) throw new Error(`缺少 --${key} 的值`)
        flags[key] = value
      }
    }
  }
  return flags
}

function cleanGitEnv() {
  const env = { ...process.env }
  delete env.GIT_DIR
  delete env.GIT_INDEX_FILE
  delete env.GIT_WORK_TREE
  delete env.GIT_CONFIG_PARAMETERS
  return env
}

const GIT_ENV = cleanGitEnv()

function git(root, args) {
  const result = spawnSync('git', args, { cwd: root, encoding: 'utf8', env: GIT_ENV })
  return {
    ok: result.status === 0,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
  }
}

function toPosix(path) {
  return path.split(sep).join('/')
}

function readServerGraph(root) {
  const serverRoot = join(root, 'server')
  const pomPath = join(serverRoot, 'pom.xml')
  if (!existsSync(pomPath)) return { modules: [], deps: new Map() }
  const text = readFileSync(pomPath, 'utf8')
  const modules = [...text.matchAll(/<module>\s*([^<\s]+)\s*<\/module>/g)].map((match) => match[1])
  const deps = new Map()
  for (const moduleName of modules) {
    const modulePom = join(serverRoot, moduleName, 'pom.xml')
    if (!existsSync(modulePom)) continue
    const pomText = readFileSync(modulePom, 'utf8')
    const moduleDeps = new Set()
    for (const block of pomText.matchAll(/<dependency>([\s\S]*?)<\/dependency>/g)) {
      const artifactId = /<artifactId>\s*([^<\s]+)\s*<\/artifactId>/.exec(block[1])?.[1]
      if (artifactId && artifactId !== moduleName && modules.includes(artifactId)) {
        moduleDeps.add(artifactId)
      }
    }
    deps.set(moduleName, moduleDeps)
  }
  return { modules, deps }
}

function downstreamClosure(graph, start) {
  const closure = new Set([start])
  let changed = true
  while (changed) {
    changed = false
    for (const [moduleName, moduleDeps] of graph.deps) {
      if (closure.has(moduleName)) continue
      if ([...moduleDeps].some((dep) => closure.has(dep))) {
        closure.add(moduleName)
        changed = true
      }
    }
  }
  return closure
}

function listTestClasses(root, modules) {
  const names = new Set()
  const walk = (dir) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, entry.name)
      if (entry.isDirectory()) {
        walk(full)
        continue
      }
      if (!entry.name.endsWith('.java')) continue
      const className = entry.name.slice(0, -'.java'.length)
      if (/(Test|Tests|TestCase)$/.test(className) || className.startsWith('Test')) {
        names.add(className)
      }
    }
  }
  for (const moduleName of modules) {
    const testRoot = join(root, 'server', moduleName, 'src', 'test', 'java')
    if (existsSync(testRoot)) walk(testRoot)
  }
  return [...names].sort()
}

function resolveBase(root, flags) {
  if (flags.staged) {
    const head = git(root, ['rev-parse', '--verify', 'HEAD^{commit}'])
    if (!head.ok) return { error: '基准缺失（无 HEAD，首次运行）' }
    return { base: head.stdout.trim(), mode: 'staged' }
  }
  const candidates = flags.base ? [flags.base] : ['dev', 'origin/dev']
  let ref = null
  for (const candidate of candidates) {
    if (git(root, ['rev-parse', '--verify', `${candidate}^{commit}`]).ok) {
      ref = candidate
      break
    }
  }
  if (!ref) return { error: `基准缺失（找不到 ${candidates.join(' / ')}）` }
  const mergeBase = git(root, ['merge-base', 'HEAD', ref])
  if (!mergeBase.ok) {
    return { error: `基准不可达（无法计算 HEAD 与 ${ref} 的共同祖先，可能历史不足）` }
  }
  return { base: mergeBase.stdout.trim(), mode: 'range', ref }
}

function parseNameStatus(stdout) {
  const changes = []
  const tokens = stdout.split('\0').filter((token) => token.length > 0)
  let index = 0
  while (index < tokens.length) {
    const status = tokens[index]
    index += 1
    if (status.startsWith('R') || status.startsWith('C')) {
      const oldPath = tokens[index]
      const path = tokens[index + 1]
      index += 2
      changes.push({ status, oldPath: toPosix(oldPath), path: toPosix(path) })
    } else {
      const path = tokens[index]
      index += 1
      changes.push({ status, path: toPosix(path) })
    }
  }
  return changes
}

function collectChanges(root, baseInfo, flags) {
  if (flags.staged) {
    const diff = git(root, ['diff', '--cached', '--name-status', '-M', '-z', baseInfo.base])
    if (!diff.ok) return { error: `检测失败（git diff --cached 失败：${diff.stderr.trim()}）` }
    return { changes: parseNameStatus(diff.stdout) }
  }
  const diff = git(root, ['diff', '--name-status', '-M', '-z', baseInfo.base])
  if (!diff.ok) return { error: `检测失败（git diff 失败：${diff.stderr.trim()}）` }
  const changes = parseNameStatus(diff.stdout)
  const untracked = git(root, ['ls-files', '--others', '--exclude-standard', '-z'])
  if (!untracked.ok) return { error: `检测失败（git ls-files 失败：${untracked.stderr.trim()}）` }
  for (const path of untracked.stdout.split('\0').filter(Boolean)) {
    changes.push({ status: '?', path: toPosix(path) })
  }
  return { changes }
}

function isMigrationPath(path) {
  return (
    path.includes('/db/migration/') ||
    path.includes('/java/db/migration/') ||
    path.includes('/resources/db/demo-migration/')
  )
}

function classifyPath(path, graph) {
  if (ROOT_FULL_FILES.has(path)) return { full: `根级 Nx/工具链配置变更：${path}` }
  if (CONTAINER_FILES.has(path)) return { container: true, reason: `容器/环境配置：${path}` }
  if (
    (path.startsWith('compose') && path.endsWith('.yaml')) ||
    /(^|\/)Dockerfile(\.[^/]+)?$/.test(path) ||
    path === 'web/nginx.conf.template'
  ) {
    return { container: true, reason: `容器/编排变更：${path}` }
  }
  if (
    path === 'Makefile' ||
    path.startsWith('.githooks/') ||
    path.startsWith('.github/') ||
    path.startsWith('scripts/') ||
    path.startsWith('tooling/') ||
    path.startsWith('integration/') ||
    path.startsWith('perf/') ||
    path.startsWith('docs/') ||
    path.endsWith('.md') ||
    DOC_OR_META_FILES.has(path) ||
    DOC_OR_META_PREFIXES.some((prefix) => path.startsWith(prefix))
  ) {
    return { tooling: true }
  }
  if (path.startsWith('web/')) {
    if (path === 'web/project.json') return { web: true, reason: 'Nx 项目配置：web' }
    if (
      path.startsWith('web/src/api/') ||
      path.startsWith('web/src/request/') ||
      path.startsWith('web/src/permission/') ||
      path === 'web/src/config/permission.ts'
    ) {
      return { crossEnd: true, web: true, serverFull: true, reason: `接口/权限跨端变更：${path}` }
    }
    if (
      path.startsWith('web/tests/api/') ||
      path.startsWith('web/tests/e2e-stack/') ||
      path.startsWith('web/tests/security/') ||
      path === 'web/playwright.api.config.ts'
    ) {
      return { web: true, integrationFast: true, reason: `真栈/接口测试变更：${path}` }
    }
    return { web: true }
  }
  if (path.startsWith('server/')) {
    if (path === 'server/pom.xml' || path === 'server/checkstyle.xml') {
      return { serverFull: true, reason: `服务端构配置变更：${path}` }
    }
    if (path.startsWith('server/sql/')) return { tooling: true }
    if (isMigrationPath(path)) {
      return {
        serverFull: true,
        integrationFast: true,
        reason: `数据库迁移覆盖服务端与集成：${path}`,
      }
    }
    const moduleName = path.split('/')[1]
    if (!graph.modules.includes(moduleName)) {
      return { full: `无法分类的服务端路径：${path}` }
    }
    if (
      path.includes('/controller/') ||
      path.includes('/vo/') ||
      CROSS_END_MODULES.has(moduleName)
    ) {
      return {
        crossEnd: true,
        web: true,
        serverFull: true,
        reason: `接口/DTO/权限跨端变更：${path}`,
      }
    }
    if (moduleName === 'lingshu-oa-server' || moduleName === 'lingshu-oa-coverage-report') {
      return { serverFull: true }
    }
    if (PUBLIC_MODULES.has(moduleName)) {
      return { serverFull: true, reason: `公共模块覆盖下游：${path}` }
    }
    const closure = downstreamClosure(graph, moduleName)
    const modules = [...closure]
      .filter((name) => name !== 'lingshu-oa-server' && name !== 'lingshu-oa-coverage-report')
      .sort()
    return { serverModules: modules, reason: `后端模块变更：${moduleName}` }
  }
  return { full: `无法分类的路径：${path}` }
}

function classify(root, changes) {
  const graph = readServerGraph(root)
  const projects = new Set()
  const reasons = new Set()
  const serverModules = new Set()
  let serverFull = false
  let web = false
  let tooling = false
  let webBuild = false
  let serverBuild = false
  let integrationFast = false
  let integrationConfig = false
  const failures = []

  const paths = []
  for (const change of changes) {
    paths.push(change.path)
    if (change.oldPath) paths.push(change.oldPath)
  }
  for (const rawPath of paths) {
    const result = classifyPath(rawPath, graph)
    if (result.full) {
      failures.push(result.full)
      continue
    }
    if (result.reason) reasons.add(result.reason)
    if (result.web) {
      web = true
      projects.add('web')
    }
    if (result.serverFull) {
      serverFull = true
      projects.add('server')
    }
    if (result.serverModules) {
      for (const item of result.serverModules) serverModules.add(item)
      projects.add('server')
    }
    if (result.tooling) {
      tooling = true
      projects.add('tooling')
    }
    if (result.integrationFast) {
      integrationFast = true
      projects.add('integration')
    }
    if (result.container) {
      webBuild = true
      serverBuild = true
      tooling = true
      integrationConfig = true
      projects.add('web')
      projects.add('server')
      projects.add('tooling')
      projects.add('integration')
    }
  }

  if (failures.length > 0) {
    return {
      mode: 'full',
      reason: failures[0],
      failures,
      projects: ['server', 'web', 'tooling', 'integration', 'perf'],
      server: { mode: 'full', modules: [], tests: [] },
      tasks: [{ project: 'all', target: 'verify', command: 'sh ./scripts/verify.sh' }],
      reasons: [...reasons],
    }
  }
  if (changes.length === 0) {
    return {
      mode: 'none',
      reason: '无变更，无需验证（运行 make verify 可跑完整门禁）',
      projects: [],
      server: { mode: 'none', modules: [], tests: [] },
      tasks: [],
      reasons: [],
    }
  }

  const tasks = []
  const orderedProjects = ['web', 'server', 'tooling', 'integration'].filter((name) =>
    projects.has(name),
  )
  if (web && !webBuild) {
    tasks.push({
      project: 'web',
      target: 'verify',
      command: './node_modules/.bin/nx run web:verify',
    })
  }
  if (webBuild) {
    tasks.push({ project: 'web', target: 'build', command: './node_modules/.bin/nx run web:build' })
  }
  let serverPlan = { mode: 'none', modules: [], tests: [] }
  if (serverFull) {
    serverPlan = { mode: 'full', modules: [], tests: [] }
    tasks.push({
      project: 'server',
      target: 'test',
      command: './node_modules/.bin/nx run server:test',
    })
  } else if (serverBuild) {
    serverPlan = { mode: 'build', modules: [], tests: [] }
    tasks.push({
      project: 'server',
      target: 'build',
      command: './node_modules/.bin/nx run server:build',
    })
  } else if (serverModules.size > 0) {
    const modules = [...serverModules].sort()
    const tests = listTestClasses(root, modules)
    serverPlan = { mode: 'modules', modules, tests }
    const testFlags =
      tests.length > 0
        ? `-Dtest=${tests.join(',')} -Dsurefire.failIfNoSpecifiedTests=false`
        : '-DskipTests compile'
    const command = `mvn -B -ntp -pl ${modules.join(',')} -am test ${testFlags}`.trim()
    tasks.push({
      project: 'server',
      target: tests.length > 0 ? 'test-modules' : 'compile-modules',
      command,
      cwd: 'server',
    })
  }
  if (tooling) {
    tasks.push({
      project: 'tooling',
      target: 'checks',
      command: './node_modules/.bin/nx run tooling:checks',
    })
  }
  if (integrationFast) {
    tasks.push({
      project: 'integration',
      target: 'fast',
      command: './node_modules/.bin/nx run integration:fast',
    })
  }
  if (integrationConfig) {
    tasks.push({
      project: 'integration',
      target: 'config-check',
      command: './node_modules/.bin/nx run integration:config-check',
    })
  }
  return {
    mode: 'affected',
    reason: [...reasons].join('；') || '按受影响项目选择',
    projects: orderedProjects,
    server: serverPlan,
    tasks,
    reasons: [...reasons],
  }
}

function describeFailure(result) {
  if (result.mode === 'full') {
    return `回退全量：${result.failures?.[0] ?? result.reason}`
  }
  if (result.mode === 'none') return result.reason
  const projectText = result.projects.join(', ') || '（无）'
  const taskText = result.tasks.map((task) => `${task.project}:${task.target}`).join(' ')
  return `受影响项目：${projectText}；任务：${taskText}`
}

function runTask(root, task) {
  const cwd = task.cwd ? join(root, task.cwd) : root
  console.log(`\n▶ ${task.project}:${task.target} — ${task.command}`)
  const result = spawnSync(task.command, {
    cwd,
    shell: true,
    stdio: 'inherit',
    env: process.env,
  })
  if (result.error) {
    console.error(`任务启动失败：${result.error.message}`)
    return 1
  }
  return result.status ?? 1
}

function main() {
  const flags = parseArgs(process.argv.slice(2))
  if (flags.help) {
    console.log(
      [
        '用法：node scripts/check.mjs [--dry-run] [--json] [--base <ref>] [--staged] [--root <dir>]',
        '  按改动路径选择受影响项目/任务；基准缺失、浅历史、检测失败或无法分类时回退全量 verify。',
      ].join('\n'),
    )
    return 0
  }
  const root = flags.root ? resolve(flags.root) : scriptRoot

  const failFull = (reason, extra = {}) => ({
    mode: 'full',
    reason,
    failures: [reason],
    projects: ['server', 'web', 'tooling', 'integration', 'perf'],
    server: { mode: 'full', modules: [], tests: [] },
    tasks: [{ project: 'all', target: 'verify', command: 'sh ./scripts/verify.sh' }],
    reasons: [],
    base: null,
    changes: [],
    ...extra,
  })

  if (!existsSync(join(root, '.git'))) {
    const result = failFull('非 git 仓库，回退全量')
    if (flags.json) console.log(JSON.stringify(result, null, 2))
    else console.log(describeFailure(result))
    if (flags['dry-run']) return 0
    return runTask(root, result.tasks[0])
  }

  const shallow = git(root, ['rev-parse', '--is-shallow-repository'])
  if (shallow.ok && shallow.stdout.trim() === 'true') {
    const result = failFull('浅历史（shallow clone），回退全量')
    return finish(result, flags, root)
  }

  const baseInfo = resolveBase(root, flags)
  if (baseInfo.error) {
    const result = failFull(baseInfo.error)
    return finish(result, flags, root)
  }

  const collected = collectChanges(root, baseInfo, flags)
  if (collected.error) {
    const result = failFull(collected.error)
    return finish(result, flags, root)
  }

  const classification = classify(root, collected.changes)
  const result = {
    ...classification,
    base: baseInfo.base,
    baseRef: baseInfo.ref ?? null,
    changes: collected.changes,
  }
  return finish(result, flags, root)
}

function finish(result, flags, root) {
  if (flags.json) {
    console.log(JSON.stringify(result, null, 2))
  } else {
    console.log(describeFailure(result))
    if (flags.verbose && result.reasons?.length > 0) {
      for (const reason of result.reasons) console.log(`  - ${reason}`)
    }
  }
  if (flags['dry-run'] || flags.json) {
    if (flags['dry-run'] && !flags.json && result.mode === 'affected') {
      for (const task of result.tasks)
        console.log(`  - ${task.project}:${task.target} → ${task.command}`)
    }
    return 0
  }
  if (result.mode === 'none') return 0
  let status = 0
  for (const task of result.tasks) {
    status = runTask(root, task)
    if (status !== 0) break
  }
  if (status === 0) console.log('\ncheck ok')
  return status
}

let exitCode
try {
  exitCode = main()
} catch (error) {
  console.error(`ERROR: ${error.message}`)
  exitCode = 1
}
process.exitCode = exitCode
