#!/usr/bin/env node
// 影响范围判定自测（#613 T06）：在临时 Git 仓库里验证普通单端、公共依赖、DTO/权限、
// 迁移、容器、工程脚本、根配置、删除/重命名/新增/未跟踪、暂存区隔离、浅历史、
// 基准缺失、无法分类与无变更的选择结果；回退全量必须指向完整 verify。
import { spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const checkScript = join(repoRoot, 'scripts', 'check.mjs')

const cleanEnv = { ...process.env }
delete cleanEnv.GIT_DIR
delete cleanEnv.GIT_INDEX_FILE
delete cleanEnv.GIT_WORK_TREE
delete cleanEnv.GIT_CONFIG_PARAMETERS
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

function assert(condition, message) {
  if (!condition) throw new Error(message)
}

function write(root, rel, content = 'x\n') {
  const target = join(root, rel)
  mkdirSync(dirname(target), { recursive: true })
  writeFileSync(target, content)
}

function git(root, args) {
  const result = spawnSync('git', args, { cwd: root, env: cleanEnv, encoding: 'utf8' })
  if (result.status !== 0) {
    throw new Error(`git ${args.join(' ')} 失败：${result.stderr || result.stdout}`)
  }
  return result.stdout ?? ''
}

function modulePom(artifact, deps = []) {
  const depsXml = deps
    .map(
      (dep) =>
        `    <dependency><groupId>com.lautung.lingshu</groupId><artifactId>${dep}</artifactId></dependency>\n`,
    )
    .join('')
  return `<project><modelVersion>4.0.0</modelVersion><artifactId>${artifact}</artifactId><dependencies>\n${depsXml}</dependencies></project>\n`
}

const MODULES = [
  'lingshu-oa-common',
  'lingshu-oa-model',
  'lingshu-oa-framework',
  'lingshu-oa-security',
  'lingshu-oa-auth',
  'lingshu-oa-expense',
  'lingshu-oa-server',
  'lingshu-oa-coverage-report',
]
const DEPS = {
  'lingshu-oa-common': [],
  'lingshu-oa-model': ['lingshu-oa-common'],
  'lingshu-oa-framework': ['lingshu-oa-common', 'lingshu-oa-model'],
  'lingshu-oa-security': ['lingshu-oa-common', 'lingshu-oa-framework'],
  'lingshu-oa-auth': ['lingshu-oa-common', 'lingshu-oa-security'],
  'lingshu-oa-expense': ['lingshu-oa-common', 'lingshu-oa-model'],
  'lingshu-oa-server': [
    'lingshu-oa-common',
    'lingshu-oa-model',
    'lingshu-oa-framework',
    'lingshu-oa-security',
    'lingshu-oa-auth',
    'lingshu-oa-expense',
  ],
  'lingshu-oa-coverage-report': [],
}

function seedRepo(root) {
  for (const file of ['nx.json', 'package.json', 'package-lock.json', '.nvmrc']) {
    write(root, file, '{}\n')
  }
  for (const file of [
    'Makefile',
    '.gitignore',
    'docs/guide.md',
    'scripts/test-round.sh',
    'scripts/foo.mjs',
    '.github/workflows/ci.yml',
    'perf/mixed.js',
    'perf/ops/round.sh',
    'tooling/project.json',
    'integration/project.json',
    'perf/project.json',
    'compose.yaml',
    '.env.example',
    '.dockerignore',
    'web/project.json',
    'web/package.json',
    'web/package-lock.json',
    'web/src/components/Foo.vue',
    'web/src/api/expense.ts',
    'web/src/permission/rules.ts',
    'web/tests/unit/foo.spec.ts',
    'web/tests/api/foo.spec.ts',
    'web/Dockerfile',
    'web/Dockerfile.runtime',
    'web/nginx.conf.template',
    'server/lingshu-oa-expense/src/main/java/repository/ExpenseRepo.java',
    'server/lingshu-oa-expense/src/main/java/controller/ExpenseController.java',
    'server/lingshu-oa-expense/src/main/java/vo/ExpenseVo.java',
    'server/lingshu-oa-expense/src/test/java/ExpenseRepoTest.java',
    'server/lingshu-oa-common/src/main/java/Result.java',
    'server/lingshu-oa-server/src/main/resources/db/migration/V1__init.sql',
    'server/lingshu-oa-server/src/main/java/App.java',
    'server/lingshu-oa-server/src/test/java/AppTest.java',
    'server/lingshu-oa-server/Dockerfile',
    'server/lingshu-oa-server/Dockerfile.runtime',
  ]) {
    write(root, file)
  }
  const modulesXml = MODULES.map((name) => `    <module>${name}</module>\n`).join('')
  write(
    root,
    'server/pom.xml',
    `<project><modelVersion>4.0.0</modelVersion><artifactId>lingshu-oa-parent</artifactId><modules>\n${modulesXml}</modules></project>\n`,
  )
  for (const name of MODULES) {
    write(root, `server/${name}/pom.xml`, modulePom(name, DEPS[name] ?? []))
  }
}

function createRepo() {
  const root = mkdtempSync(join(tmpdir(), 'check-selftest-'))
  seedRepo(root)
  git(root, ['init', '-q', '-b', 'dev'])
  git(root, ['config', 'user.email', 'check-selftest@example.invalid'])
  git(root, ['config', 'user.name', 'check selftest'])
  git(root, ['add', '-A'])
  git(root, ['commit', '-qm', 'init'])
  git(root, ['checkout', '-q', '-b', 'feat'])
  return {
    root,
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

function runCheck(root, args = []) {
  const result = spawnSync(
    process.execPath,
    [checkScript, '--root', root, '--dry-run', '--json', ...args],
    { cwd: repoRoot, env: cleanEnv, encoding: 'utf8', timeout: 30000 },
  )
  if (result.status !== 0) {
    throw new Error(`check.mjs 应成功退出（dry-run）：${result.status}\n${result.stderr}`)
  }
  try {
    return JSON.parse(result.stdout)
  } catch (error) {
    throw new Error(`check.mjs 输出不是 JSON：${result.stdout.slice(0, 300)}`, { cause: error })
  }
}

function scenario(name, setup, check) {
  test(name, () => {
    const repo = createRepo()
    try {
      setup(repo)
      check(runCheck(repo.root, ['--base', 'dev']), repo)
    } finally {
      repo.cleanup()
    }
  })
}

function modify(repo, rel, content) {
  write(repo.root, rel, content)
}

function targets(result) {
  return result.tasks.map((task) => `${task.project}:${task.target}`)
}

scenario(
  '单前端组件修改 → 只选 web',
  (repo) => modify(repo, 'web/src/components/Foo.vue', 'changed\n'),
  (result) => {
    assert(result.mode === 'affected', `应走范围选择，实际 ${result.mode}：${result.reason}`)
    assert(result.projects.join(',') === 'web', `应只选 web：${result.projects.join(',')}`)
    assert(targets(result).join(' ') === 'web:verify', `任务应只有 web:verify：${targets(result)}`)
  },
)

scenario(
  '单后端域模块修改 → 只跑该模块定向测试',
  (repo) =>
    modify(
      repo,
      'server/lingshu-oa-expense/src/main/java/repository/ExpenseRepo.java',
      'changed\n',
    ),
  (result) => {
    assert(result.mode === 'affected', `应走范围选择：${result.reason}`)
    assert(result.projects.join(',') === 'server', `应只选 server：${result.projects.join(',')}`)
    assert(result.server.mode === 'modules', `应为模块模式：${result.server.mode}`)
    assert(
      result.server.modules.includes('lingshu-oa-expense'),
      `应包含 expense：${result.server.modules}`,
    )
    assert(
      !result.server.modules.includes('lingshu-oa-server'),
      `单模块快速验证不应包含装配模块：${result.server.modules}`,
    )
    assert(
      result.server.tests.includes('ExpenseRepoTest'),
      `应带上模块测试类：${result.server.tests}`,
    )
    const task = result.tasks[0]
    assert(task.target === 'test-modules', `任务应为 test-modules：${task.target}`)
    assert(task.command.includes('-Dtest=ExpenseRepoTest'), `应定向测试：${task.command}`)
    assert(task.command.includes('-pl lingshu-oa-expense'), `应指定模块：${task.command}`)
  },
)

scenario(
  '后端公共模块修改 → 覆盖下游服务端测试',
  (repo) => modify(repo, 'server/lingshu-oa-common/src/main/java/Result.java', 'changed\n'),
  (result) => {
    assert(result.mode === 'affected', `应走范围选择：${result.reason}`)
    assert(result.server.mode === 'full', `公共模块应覆盖下游全量服务端测试：${result.server.mode}`)
    assert(targets(result).includes('server:test'), `应运行 server:test：${targets(result)}`)
    assert(
      result.reasons.some((item) => item.includes('公共模块')),
      `应说明公共模块原因：${result.reasons}`,
    )
  },
)

scenario(
  'DTO/接口跨端修改 → 前后端同时验证',
  (repo) => modify(repo, 'server/lingshu-oa-expense/src/main/java/vo/ExpenseVo.java', 'changed\n'),
  (result) => {
    assert(result.mode === 'affected', `应走范围选择：${result.reason}`)
    assert(
      result.projects.includes('web') && result.projects.includes('server'),
      `应同时选 web 与 server`,
    )
    assert(result.server.mode === 'full', `跨端应覆盖服务端测试：${result.server.mode}`)
    assert(targets(result).includes('web:verify'), `应运行 web:verify：${targets(result)}`)
    assert(targets(result).includes('server:test'), `应运行 server:test：${targets(result)}`)
  },
)

scenario(
  '权限模块修改 → 跨端验证',
  (repo) => modify(repo, 'web/src/permission/rules.ts', 'changed\n'),
  (result) => {
    assert(
      result.projects.includes('web') && result.projects.includes('server'),
      `权限跨端应选双端`,
    )
    assert(result.server.mode === 'full', `跨端应覆盖服务端测试：${result.server.mode}`)
  },
)

scenario(
  '数据库迁移变更 → 服务端测试与集成',
  (repo) =>
    modify(repo, 'server/lingshu-oa-server/src/main/resources/db/migration/V2__x.sql', '-- x\n'),
  (result) => {
    assert(result.server.mode === 'full', `迁移应覆盖服务端测试：${result.server.mode}`)
    assert(targets(result).includes('integration:fast'), `迁移应覆盖集成：${targets(result)}`)
    assert(
      result.reasons.some((item) => item.includes('迁移')),
      `应说明迁移原因：${result.reasons}`,
    )
  },
)

scenario(
  '容器/编排变更 → 两端构建与自测',
  (repo) => modify(repo, 'compose.yaml', 'changed: true\n'),
  (result) => {
    const list = targets(result)
    assert(list.includes('web:build'), `应触发前端构建：${list}`)
    assert(list.includes('server:build'), `应触发服务端构建：${list}`)
    assert(list.includes('tooling:checks'), `应触发工程自测：${list}`)
    assert(list.includes('integration:config-check'), `应校验编排配置：${list}`)
  },
)

scenario(
  '运行时 Dockerfile 变更 → 两端构建与自测',
  (repo) => modify(repo, 'web/Dockerfile.runtime', 'changed: true\n'),
  (result) => {
    const list = targets(result)
    assert(list.includes('web:build'), `应触发前端构建：${list}`)
    assert(list.includes('server:build'), `应触发服务端构建：${list}`)
    assert(list.includes('tooling:checks'), `应触发工程自测：${list}`)
    assert(list.includes('integration:config-check'), `应校验编排配置：${list}`)
  },
)

scenario(
  '工程脚本变更 → 工具链自测',
  (repo) => modify(repo, 'scripts/test-round.sh', 'changed\n'),
  (result) => {
    assert(result.projects.join(',') === 'tooling', `应只选 tooling：${result.projects}`)
    assert(targets(result).join(' ') === 'tooling:checks', `任务应为工具链自测：${targets(result)}`)
  },
)

scenario(
  '根级 Nx 配置变更 → 回退全量',
  (repo) => modify(repo, 'nx.json', '{"changed":true}\n'),
  (result) => {
    assert(result.mode === 'full', `根配置应回退全量：${result.mode}`)
    assert(result.reason.includes('根级'), `应说明根级配置原因：${result.reason}`)
    assert(
      result.tasks[0].command.includes('verify.sh'),
      `回退应执行完整 verify：${result.tasks[0]}`,
    )
  },
)

scenario(
  '根 package.json / .nvmrc 变更 → 回退全量',
  (repo) => {
    modify(repo, 'package.json', '{"changed":true}\n')
    modify(repo, '.nvmrc', '22.24.1\n')
  },
  (result) => {
    assert(result.mode === 'full', `根工具链配置应回退全量：${result.mode}`)
  },
)

scenario(
  '删除前端文件 → 选 web',
  (repo) => {
    git(repo.root, ['rm', '-q', 'web/src/components/Foo.vue'])
  },
  (result) => {
    assert(
      result.mode === 'affected' && result.projects.join(',') === 'web',
      `删除应选 web：${JSON.stringify(result.projects)}`,
    )
  },
)

scenario(
  '重命名前端文件 → 选 web',
  (repo) => {
    git(repo.root, ['mv', 'web/src/components/Foo.vue', 'web/src/components/Bar.vue'])
  },
  (result) => {
    assert(
      result.mode === 'affected' && result.projects.join(',') === 'web',
      `重命名应选 web：${JSON.stringify(result.projects)}`,
    )
    assert(
      result.changes.some((change) => change.status.startsWith('R')),
      `应识别重命名状态：${JSON.stringify(result.changes)}`,
    )
  },
)

scenario(
  '未跟踪新增文件 → 选 web',
  (repo) => modify(repo, 'web/src/components/New.vue', 'new\n'),
  (result) => {
    assert(
      result.mode === 'affected' && result.projects.join(',') === 'web',
      `未跟踪文件应选 web：${JSON.stringify(result.projects)}`,
    )
    assert(
      result.changes.some((change) => change.status === '?'),
      '应包含未跟踪变更',
    )
  },
)

test('暂存区隔离：--staged 只看暂存内容，不读取未暂存改动', () => {
  const repo = createRepo()
  try {
    modify(repo, 'web/src/components/Foo.vue', 'staged-change\n')
    git(repo.root, ['add', 'web/src/components/Foo.vue'])
    modify(
      repo,
      'server/lingshu-oa-expense/src/main/java/repository/ExpenseRepo.java',
      'unstaged\n',
    )
    const staged = runCheck(repo.root, ['--staged'])
    assert(staged.projects.join(',') === 'web', `--staged 应只选 web：${staged.projects}`)
    const all = runCheck(repo.root, ['--base', 'dev'])
    assert(all.projects.includes('server'), `本地默认应包含未暂存改动：${all.projects}`)
  } finally {
    repo.cleanup()
  }
})

test('基准缺失（首次运行）→ 回退全量', () => {
  const repo = createRepo()
  try {
    modify(repo, 'web/src/components/Foo.vue', 'changed\n')
    const result = runCheck(repo.root, ['--base', 'no-such-base'])
    assert(result.mode === 'full', `基准缺失应回退全量：${result.mode}`)
    assert(result.reason.includes('基准缺失'), `应说明基准缺失：${result.reason}`)
    assert(result.tasks[0].command.includes('verify.sh'), '回退应执行完整 verify')
  } finally {
    repo.cleanup()
  }
})

test('显式基准提交 SHA 与分支比较结果一致', () => {
  const repo = createRepo()
  try {
    const devSha = git(repo.root, ['rev-parse', 'dev']).trim()
    modify(repo, 'web/src/components/Foo.vue', 'changed\n')
    const byBranch = runCheck(repo.root, ['--base', 'dev'])
    const bySha = runCheck(repo.root, ['--base', devSha])
    assert(
      byBranch.projects.join(',') === 'web' && bySha.projects.join(',') === 'web',
      '按 SHA 比较应选 web',
    )
  } finally {
    repo.cleanup()
  }
})

test('浅历史（shallow clone）→ 回退全量', () => {
  const origin = createRepo()
  const shallowParent = mkdtempSync(join(tmpdir(), 'check-shallow-'))
  const shallow = join(shallowParent, 'repo')
  try {
    modify(origin, 'web/src/components/Foo.vue', 'second\n')
    git(origin.root, ['add', '-A'])
    git(origin.root, ['commit', '-qm', 'second'])
    const clone = spawnSync(
      'git',
      ['clone', '-q', '--depth', '1', '-b', 'feat', `file://${origin.root}`, shallow],
      { env: cleanEnv, encoding: 'utf8' },
    )
    assert(clone.status === 0, `shallow clone 失败：${clone.stderr}`)
    git(shallow, ['config', 'user.email', 'check-selftest@example.invalid'])
    git(shallow, ['config', 'user.name', 'check selftest'])
    modify({ root: shallow }, 'web/src/components/Foo.vue', 'third\n')
    const result = runCheck(shallow, ['--base', 'HEAD'])
    assert(result.mode === 'full', `浅历史应回退全量：${result.mode}（${result.reason}）`)
    assert(result.reason.includes('浅历史'), `应说明浅历史：${result.reason}`)
  } finally {
    origin.cleanup()
    rmSync(shallowParent, { recursive: true, force: true })
  }
})

scenario(
  '无法分类的路径 → 回退全量',
  (repo) => modify(repo, 'weird/data.bin', 'binary\n'),
  (result) => {
    assert(result.mode === 'full', `无法分类应回退全量：${result.mode}`)
    assert(result.reason.includes('无法分类'), `应说明无法分类：${result.reason}`)
  },
)

scenario(
  '无变更 → 不执行任务',
  () => {},
  (result) => {
    assert(result.mode === 'none', `无变更应为 none：${result.mode}`)
    assert(result.tasks.length === 0, `无变更不应有任务：${result.tasks}`)
  },
)

scenario(
  '接口测试变更 → web 与真栈集成',
  (repo) => modify(repo, 'web/tests/api/foo.spec.ts', 'changed\n'),
  (result) => {
    assert(
      result.projects.includes('web') && result.projects.includes('integration'),
      `应选 web 与 integration：${result.projects}`,
    )
    assert(
      targets(result).includes('integration:fast'),
      `应运行 integration:fast：${targets(result)}`,
    )
  },
)

scenario(
  '压测脚本变更 → 工具链自测（不主动跑破坏性压测）',
  (repo) => modify(repo, 'perf/mixed.js', 'changed\n'),
  (result) => {
    assert(result.projects.join(',') === 'tooling', `应只选 tooling：${result.projects}`)
  },
)

if (failures.length > 0) {
  console.error('影响范围判定自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`check self-test ok (${passed} cases)`)
