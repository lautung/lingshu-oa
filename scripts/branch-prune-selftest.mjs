#!/usr/bin/env node
// scripts/branch-prune.sh 的离线行为自测（#425）。
//
// 为什么需要：分支盘点的判据（已合并 / squash 已落地 / 独占内容）与「main、dev 永不删除」
// 都是**安全性质**，靠人对着真仓库手工验证两次（2026-12-02、2026-12-11）已经出过一次事故：
// 第二次把 main 塞进了 `git branch -D` 的循环，删掉了本地 main。这里在临时仓库里复现全部
// 三条判据与 --apply，并用一条「改造脚本副本」的注入用例证明白名单有判别力。
import { execFileSync, spawnSync } from 'node:child_process'
import {
  chmodSync,
  copyFileSync,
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
const realBranchPrune = resolve(repoRoot, 'scripts/branch-prune.sh')
const realScriptText = readFileSync(realBranchPrune, 'utf8')

// `check:self` 用它做注入验证：那一步只需要「白名单被改掉时这里的守卫会红」，
// 不需要整套沙箱。整套 10 例要 13 秒，注入一次再跑一遍会把 verify:static 拖长一倍。
// 调度放在文件末尾：在这里调用会在 `templates` 等声明之前执行（TDZ）。
function assertWhitelistGuard() {
  const whitelist = 'main | dev | HEAD)'
  const occurrences = realScriptText.split(whitelist).length - 1
  if (occurrences < 4) {
    // 报错必须点名 file:line（docs/agents/testing.md 门禁自测一节）。全部被改掉时找不到
    // 残留行号，就指向「保护名单原本应该在的位置」——第一处 `case` 分派。
    const lines = realScriptText.split('\n')
    const found = lines.findIndex((text) => text.includes(whitelist))
    const fallback = lines.findIndex((text) => text.includes('case "$branch" in'))
    const line = found >= 0 ? found + 1 : fallback + 1
    console.error(
      `✗ scripts/branch-prune.sh:${line} 里硬编码白名单 \`${whitelist}\` ` +
        `只剩 ${occurrences} 处（期望 ≥4）：main/dev 的删除保护被削弱了（#425）`,
    )
    process.exit(1)
  }
}

// 沙箱里跑真 git：屏蔽本机全局/系统配置，避免签名、别名、默认分支之类的外部状态漏进来。
const cleanEnv = { ...process.env }
delete cleanEnv.GIT_DIR
delete cleanEnv.GIT_INDEX_FILE
delete cleanEnv.GIT_WORK_TREE
cleanEnv.GIT_CONFIG_GLOBAL = '/dev/null'
cleanEnv.GIT_CONFIG_SYSTEM = '/dev/null'
cleanEnv.GIT_TERMINAL_PROMPT = '0'

function git(cwd, args) {
  return execFileSync('git', args, { cwd, env: cleanEnv, encoding: 'utf8' })
}

function commitFile(repo, name, content, message) {
  writeFileSync(join(repo, name), content)
  git(repo, ['add', name])
  git(repo, ['commit', '-qm', message])
}

function createSandbox({ seed = false } = {}) {
  const root = mkdtempSync(join(tmpdir(), 'branch-prune-selftest-'))
  const repo = join(root, 'repo')
  const origin = join(root, 'origin.git')

  // 模板建一次、每个用例 cp -R 一份：9 个用例各自从零 init/commit/push 要 13 秒，
  // 拷贝模板只要 0.2 秒（门禁是每个提交都跑的，不能占十几秒）。
  const template = templateFor(seed)
  execFileSync('cp', ['-R', template.repo, repo], { env: cleanEnv })
  execFileSync('cp', ['-R', template.origin, origin], { env: cleanEnv })
  // 仓库 config 里记的是模板的远端路径，拷贝后必须改指到本沙箱的裸仓库。
  git(repo, ['remote', 'set-url', 'origin', origin])

  mkdirSync(join(repo, 'scripts'))

  return {
    root,
    repo,
    origin,
    cleanup() {
      rmSync(root, { recursive: true, force: true })
    },
  }
}

// 模板在进程内惰性构建一次并缓存；两种形态（干净 / 已造分支）各一份。
const templates = new Map()

function templateFor(seed) {
  const key = seed ? 'seeded' : 'clean'
  if (templates.has(key)) return templates.get(key)

  const root = mkdtempSync(join(tmpdir(), `branch-prune-template-${key}-`))
  const repo = join(root, 'repo')
  const origin = join(root, 'origin.git')
  mkdirSync(repo)

  // 远端用裸仓库而不是真网络：fetch/push 都走本地路径，行为与 GitHub 一致到我们用的那几步。
  git(root, ['init', '-q', '--bare', origin])
  git(repo, ['init', '-q', '-b', 'dev'])
  git(repo, ['config', 'user.email', 'branch-prune-selftest@example.invalid'])
  git(repo, ['config', 'user.name', 'branch-prune selftest'])
  commitFile(repo, 'README.md', 'init\n', 'init')
  // ignored 用例需要主仓库里已提交的 .gitignore：现场写会以 ?? 出现在 status 里，
  // 用例就变成测「有未跟踪文件」，测不到「只有被忽略文件」。
  commitFile(repo, '.gitignore', 'node_modules/\n.env*\n', 'chore: ignore build artifacts')
  git(repo, ['remote', 'add', 'origin', origin])
  git(repo, ['push', '-q', '-u', 'origin', 'dev'])
  // 发布线与集成线同点起步，两条都要在保护名单里。
  git(repo, ['branch', 'main', 'dev'])
  git(repo, ['push', '-q', 'origin', 'main'])
  // 裸仓库 HEAD 必须钉到 dev：git 不同版本/配置下 `init --bare` 的默认分支不同
  // （master 或 main），而 receive.denyDeleteCurrent 会拒绝删除 HEAD 指向的分支。
  // 不钉的话，`origin/main` 能否被删取决于环境——CI 上这条断言就红过。
  git(origin, ['symbolic-ref', 'HEAD', 'refs/heads/dev'])
  if (seed) seedBranches({ repo })

  const template = { root, repo, origin }
  templates.set(key, template)
  process.once('exit', () => rmSync(root, { recursive: true, force: true }))
  for (const [signal, exitCode] of [
    ['SIGINT', 130],
    ['SIGTERM', 143],
  ]) {
    process.once(signal, () => {
      rmSync(root, { recursive: true, force: true })
      process.exit(exitCode)
    })
  }
  return template
}

// 三条判据各造一个分支：普通合并、单提交 squash、多提交 squash，外加一个独占内容。
function seedBranches({ repo }) {
  git(repo, ['checkout', '-q', '-b', 'feat/merged'])
  commitFile(repo, 'merged.txt', 'm\n', 'feat: merged change')
  git(repo, ['checkout', '-q', 'dev'])
  git(repo, ['merge', '-q', '--no-ff', '-m', 'merge feat/merged', 'feat/merged'])

  git(repo, ['checkout', '-q', '-b', 'feat/squashed'])
  commitFile(repo, 'squashed.txt', 's\n', 'feat: squashed change')
  git(repo, ['checkout', '-q', 'dev'])
  git(repo, ['merge', '-q', '--squash', 'feat/squashed'])
  git(repo, ['commit', '-qm', 'squash feat/squashed'])

  // 多提交分支：squash 之后逐提交 patch-id 全对不上，git cherry 会整片报 '+'。
  git(repo, ['checkout', '-q', '-b', 'feat/squashed-multi'])
  commitFile(repo, 'multi-a.txt', 'a\n', 'feat: multi part one')
  commitFile(repo, 'multi-b.txt', 'b\n', 'feat: multi part two')
  git(repo, ['checkout', '-q', 'dev'])
  git(repo, ['merge', '-q', '--squash', 'feat/squashed-multi'])
  git(repo, ['commit', '-qm', 'squash feat/squashed-multi'])

  git(repo, ['checkout', '-q', '-b', 'feat/unique'])
  commitFile(repo, 'unique.txt', 'u\n', 'feat: unique change')
  git(repo, ['checkout', '-q', 'dev'])

  // dev 上落地后又被 revert，随后有人重做同一改动：patch-id 会命中旧提交（历史出现过
  // 同一处改动），把仍有独占内容的分支误判成已落地并删除。内容比对不会。
  git(repo, ['checkout', '-q', '-b', 'feat/reverted'])
  commitFile(repo, 'reverted.txt', 'same\n', 'feat: change that gets reverted')
  git(repo, ['checkout', '-q', 'dev'])
  git(repo, ['merge', '-q', '--squash', 'feat/reverted'])
  git(repo, ['commit', '-qm', 'squash feat/reverted'])
  git(repo, ['rm', '-q', 'reverted.txt'])
  git(repo, ['commit', '-qm', 'revert feat/reverted'])
  git(repo, ['checkout', '-q', '-b', 'feat/redo'])
  commitFile(repo, 'reverted.txt', 'same\n', 'feat: redo the same change')
  git(repo, ['checkout', '-q', 'dev'])

  // 同一失效模式的另一半：分支**保留原提交**，dev 先 squash 落地再 revert。
  // `git cherry` 会报 '-'（补丁确实出现过），按 cherry 早返回就会删掉唯一副本。
  git(repo, ['checkout', '-q', '-b', 'feat/landed-then-reverted'])
  commitFile(repo, 'landed-then-reverted.txt', 'only-copy\n', 'feat: change that gets reverted')
  git(repo, ['checkout', '-q', 'dev'])
  git(repo, ['merge', '-q', '--squash', 'feat/landed-then-reverted'])
  git(repo, ['commit', '-qm', 'squash feat/landed-then-reverted'])
  git(repo, ['rm', '-q', 'landed-then-reverted.txt'])
  git(repo, ['commit', '-qm', 'revert feat/landed-then-reverted'])

  // 非 ASCII 路径：`git diff --name-only` 会加引号与八进制转义，两边 rev-parse 同时失败、
  // 空串相等 → 误判 landed。必须用 `--raw -z` 才拿得到真路径。
  git(repo, ['checkout', '-q', '-b', 'feat/cjk'])
  commitFile(repo, '说明.md', '内容\n', 'feat: 说明文档')
  git(repo, ['checkout', '-q', 'dev'])

  // 只比 blob 会漏掉 mode：内容相同、可执行位不同时 dev 上是丢失的意图。
  git(repo, ['checkout', '-q', '-b', 'feat/mode'])
  commitFile(repo, 'script.sh', '#!/bin/sh\necho hi\n', 'feat: add script')
  execFileSync('chmod', ['+x', join(repo, 'script.sh')])
  git(repo, ['add', 'script.sh'])
  git(repo, ['commit', '-qm', 'feat: make script executable'])
  git(repo, ['checkout', '-q', 'dev'])
  // dev 独立加同内容文件但不可执行：blob 相同、mode 不同。
  commitFile(repo, 'script.sh', '#!/bin/sh\necho hi\n', 'chore: dev adds same script content')

  // 改名折叠：dev 独立新增了与改名目标同内容的文件时，源文件的删除不进 name-only。
  git(repo, ['checkout', '-q', '-b', 'feat/rename'])
  git(repo, ['mv', 'README.md', 'renamed-readme.md'])
  git(repo, ['commit', '-qm', 'feat: rename readme'])
  git(repo, ['checkout', '-q', 'dev'])
  commitFile(repo, 'renamed-readme.md', 'init\n', 'chore: dev adds same-name file')

  // 路径含制表符：`git diff --raw -z` 是两条 NUL 记录（元数据、路径各一条），
  // 按 \t 切会在无制表符时原样返回元数据、在路径含 \t 时把路径截断，两侧 rev-parse
  // 同时成空 → 误判 landed 并删掉唯一副本。
  git(repo, ['checkout', '-q', '-b', 'feat/tabpath'])
  commitFile(repo, 'a\tb.txt', 'TAB-ONLY-COPY\n', 'feat: file whose name has a tab')
  git(repo, ['checkout', '-q', 'dev'])

  // 同名两边分叉：本地停在已合并点，远端被追加了一个未合并提交。
  // 只按本地判一次状态会把远端那条未合并提交一起删掉（真实误删，不只是少删）。
  git(repo, ['checkout', '-q', '-b', 'feat/diverged'])
  commitFile(repo, 'diverged.txt', 'd\n', 'feat: diverged change')
  git(repo, ['checkout', '-q', 'dev'])
  git(repo, ['merge', '-q', '--squash', 'feat/diverged'])
  git(repo, ['commit', '-qm', 'squash feat/diverged'])
  git(repo, ['push', '-q', 'origin', 'dev'])
  git(repo, ['push', '-q', 'origin', 'feat/diverged'])
  // 远端追一个提交，本地分支仍停在落地前的点：pesky 场景由远端侧独立建出来。
  const remoteOnly = join(repo, '..', 'remote-append')
  git(repo, ['worktree', 'add', '-q', '--detach', remoteOnly, 'origin/feat/diverged'])
  commitFile(remoteOnly, 'remote-late.txt', 'rl\n', 'feat: appended on remote')
  git(remoteOnly, ['push', '-q', 'origin', 'HEAD:feat/diverged'])
  git(repo, ['worktree', 'remove', '--force', remoteOnly])
  git(repo, ['fetch', '-q', 'origin'])

  // dev 必须先推：判据全都对着 origin/dev，远端停在 init 时什么都会判成独占内容。
  git(repo, [
    'push',
    '-q',
    'origin',
    'feat/merged',
    'feat/squashed',
    'feat/squashed-multi',
    'feat/unique',
    'feat/redo',
    'feat/landed-then-reverted',
    'feat/cjk',
    'feat/mode',
    'feat/rename',
    'feat/tabpath',
  ])
}

function runPrune({ repo }, args = []) {
  const result = spawnSync('bash', [join(repo, 'scripts/branch-prune.sh'), ...args], {
    cwd: repo,
    env: cleanEnv,
    encoding: 'utf8',
  })
  return {
    status: result.status,
    stdout: result.stdout ?? '',
    stderr: result.stderr ?? '',
  }
}

function rowsOf(stdout) {
  return stdout
    .split('\n')
    .filter((line) => line.split('\t').length >= 3)
    .filter((line) => !line.startsWith('branch\tstatus\t'))
}

function statusOf(stdout, name) {
  const row = rowsOf(stdout).find((line) => line.split('\t')[0] === name)
  return row ? row.split('\t')[1] : null
}

function localBranches({ repo }) {
  return git(repo, ['for-each-ref', '--format=%(refname:short)', 'refs/heads'])
    .split('\n')
    .filter(Boolean)
}

function remoteBranches({ repo }) {
  return git(repo, ['for-each-ref', '--format=%(refname:short)', 'refs/remotes/origin'])
    .split('\n')
    .filter((name) => name && name !== 'origin')
}

function runAll() {
  let passed = 0
  const failures = []

  // 沙箱只装被测脚本本身，不装模板分支：`seed: true` 的用例拿分好分支的模板，
  // 干净用例拿空模板，两者都省掉重复 init/commit/push。
  function test(name, options, fn) {
    if (typeof options === 'function') [options, fn] = [{}, options]
    const { seed = false } = options
    const sandbox = createSandbox({ seed })
    try {
      copyFileSync(realBranchPrune, join(sandbox.repo, 'scripts/branch-prune.sh'))
      chmodSync(join(sandbox.repo, 'scripts/branch-prune.sh'), 0o755)
      fn(sandbox)
      passed += 1
    } catch (error) {
      failures.push(`✗ ${name}：${error.message}`)
    } finally {
      sandbox.cleanup()
    }
  }

  function assert(condition, message) {
    if (!condition) throw new Error(message)
  }

  test('clean · 只有 dev/main 时输出空表并退出 0', (sandbox) => {
    const res = runPrune(sandbox)
    assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
    assert(rowsOf(res.stdout).length === 0, `期望空表，实际：${rowsOf(res.stdout).join(' | ')}`)
    assert(res.stdout.includes('跳过保护分支'), `应说明跳过了保护分支，实际：${res.stdout}`)
  })

  test('merged · dry-run 判为 merged 且不删除', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox)
    assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
    assert(
      statusOf(res.stdout, 'feat/merged') === 'merged',
      `feat/merged 应判 merged，实际 ${statusOf(res.stdout, 'feat/merged')}\n${res.stdout}`,
    )
    assert(
      localBranches(sandbox).includes('feat/merged'),
      'dry-run 不应删除任何分支（2026-12-11 事故形态：默认就删）',
    )
  })

  test('squash-landed · 单提交分支', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox)
    assert(
      statusOf(res.stdout, 'feat/squashed') === 'squash-landed',
      `feat/squashed 应判 squash-landed，实际 ${statusOf(res.stdout, 'feat/squashed')}\n${res.stdout}`,
    )
  })

  test(
    'squash-landed · 多提交分支（逐提交 patch-id 对不上，靠累计 diff 兜底）',
    { seed: true },
    (sandbox) => {
      const res = runPrune(sandbox)
      assert(
        statusOf(res.stdout, 'feat/squashed-multi') === 'squash-landed',
        `feat/squashed-multi 应判 squash-landed，实际 ${statusOf(
          res.stdout,
          'feat/squashed-multi',
        )}\n${res.stdout}`,
      )
    },
  )

  // 落地后被 revert、随后重做同一改动：patch-id 会命中旧提交（内容形状一样），
  // 内容比对不会——dev 上该文件现在不存在。判错的代价是把独占内容删掉。
  test('squash 判据 · revert 后重做同一改动仍算独占内容', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox, ['--apply'])
    assert(
      statusOf(res.stdout, 'feat/redo') === 'HAS-UNIQUE-CONTENT',
      `feat/redo 应判 HAS-UNIQUE-CONTENT，实际 ${statusOf(res.stdout, 'feat/redo')}\n${res.stdout}`,
    )
    assert(localBranches(sandbox).includes('feat/redo'), 'feat/redo 不应被删')
    assert(remoteBranches(sandbox).includes('origin/feat/redo'), 'feat/redo 的远端不应被删')
  })

  // 同一失效模式的另一半：分支保留原提交，dev 先 squash 再 revert。`git cherry` 会报 '-'
  // （补丁出现过），按 cherry 早返回会删掉唯一副本（复审 P0）。
  test(
    'squash 判据 · squash 后 revert 且分支保留原提交，仍算独占内容',
    { seed: true },
    (sandbox) => {
      const res = runPrune(sandbox, ['--apply'])
      assert(
        statusOf(res.stdout, 'feat/landed-then-reverted') === 'HAS-UNIQUE-CONTENT',
        `应判 HAS-UNIQUE-CONTENT，实际 ${statusOf(
          res.stdout,
          'feat/landed-then-reverted',
        )}\n${res.stdout}`,
      )
      assert(
        localBranches(sandbox).includes('feat/landed-then-reverted'),
        '唯一副本所在的分支被删了',
      )
      assert(
        remoteBranches(sandbox).includes('origin/feat/landed-then-reverted'),
        '唯一副本所在的远端分支被删了',
      )
    },
  )

  // 非 ASCII 路径：`--name-only` 加引号与八进制转义会让两边 rev-parse 同时失败、空串相等。
  test('squash 判据 · 非 ASCII 路径不被引号转义误判', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox)
    assert(
      statusOf(res.stdout, 'feat/cjk') === 'HAS-UNIQUE-CONTENT',
      `feat/cjk 应判 HAS-UNIQUE-CONTENT，实际 ${statusOf(res.stdout, 'feat/cjk')}\n${res.stdout}`,
    )
  })

  // 只比 blob 漏掉 mode：内容相同、可执行位不同时 dev 上是丢失的意图。
  test('squash 判据 · mode 差异算独占内容', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox)
    assert(
      statusOf(res.stdout, 'feat/mode') === 'HAS-UNIQUE-CONTENT',
      `feat/mode 应判 HAS-UNIQUE-CONTENT，实际 ${statusOf(res.stdout, 'feat/mode')}\n${res.stdout}`,
    )
  })

  // 不给 --no-renames 时改名被折叠，源文件的删除不进清单。
  test('squash 判据 · 改名不被折叠成新增', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox)
    assert(
      statusOf(res.stdout, 'feat/rename') === 'HAS-UNIQUE-CONTENT',
      `feat/rename 应判 HAS-UNIQUE-CONTENT，实际 ${statusOf(
        res.stdout,
        'feat/rename',
      )}\n${res.stdout}`,
    )
  })

  // 路径含制表符：`--raw -z` 是两条 NUL 记录，按 \t 切会把路径截断、两侧 rev-parse 成空。
  test('squash 判据 · 路径含制表符不被截断', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox, ['--apply'])
    assert(
      statusOf(res.stdout, 'feat/tabpath') === 'HAS-UNIQUE-CONTENT',
      `feat/tabpath 应判 HAS-UNIQUE-CONTENT，实际 ${statusOf(
        res.stdout,
        'feat/tabpath',
      )}\n${res.stdout}`,
    )
    assert(localBranches(sandbox).includes('feat/tabpath'), '唯一副本所在的分支被删了')
  })

  test('unique · 未合并分支判为 HAS-UNIQUE-CONTENT 且不删除', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox)
    assert(
      statusOf(res.stdout, 'feat/unique') === 'HAS-UNIQUE-CONTENT',
      `feat/unique 应判 HAS-UNIQUE-CONTENT，实际 ${statusOf(res.stdout, 'feat/unique')}\n${res.stdout}`,
    )
    const applied = runPrune(sandbox, ['--apply'])
    assert(applied.status === 0, `--apply 期望退出码 0，实际 ${applied.status}\n${applied.stderr}`)
    assert(
      localBranches(sandbox).includes('feat/unique'),
      'HAS-UNIQUE-CONTENT 的分支不删，只列给人工决定',
    )
  })

  test(
    '--apply · 本地与远端 landed 分支都删掉，unique 与保护分支留下',
    { seed: true },
    (sandbox) => {
      const res = runPrune(sandbox, ['--apply'])
      assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)

      const local = localBranches(sandbox)
      const remote = remoteBranches(sandbox)
      for (const landed of ['feat/merged', 'feat/squashed', 'feat/squashed-multi']) {
        assert(!local.includes(landed), `本地 ${landed} 应已删除`)
        assert(!remote.includes(`origin/${landed}`), `远端 ${landed} 应已删除`)
      }
      assert(local.includes('feat/unique'), '本地 feat/unique 不应被删')
      assert(remote.includes('origin/feat/unique'), '远端 feat/unique 不应被删')
      assert(local.includes('main') && local.includes('dev'), 'main/dev 本地分支必须存活')
      assert(remote.includes('origin/main'), '远端 main 必须存活')
      assert(remote.includes('origin/dev'), '远端 dev 必须存活')
      assert(
        res.stdout.includes('git push origin --delete'),
        `远端删除应以 git push origin --delete 形式标注，实际：${res.stdout}`,
      )
    },
  )

  test('--apply · 已合并分支的 worktree 一并清掉', { seed: true }, (sandbox) => {
    const worktreePath = join(sandbox.root, 'wt-squashed')
    git(sandbox.repo, ['worktree', 'add', '-q', worktreePath, 'feat/squashed'])

    const res = runPrune(sandbox, ['--apply'])
    assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
    assert(!existsSync(worktreePath), `worktree ${worktreePath} 应已移除`)
    assert(!localBranches(sandbox).includes('feat/squashed'), 'worktree 清掉后分支也应删除')
  })

  // `worktree remove --force` 会连未提交改动一起抹掉，且不可逆。落地分支的 worktree
  // 里留 WIP 是常见状态，静默丢弃不可接受——有改动就只列不删。
  test('--apply · worktree 有未提交改动时保留它', { seed: true }, (sandbox) => {
    const worktreePath = join(sandbox.root, 'wt-dirty')
    git(sandbox.repo, ['worktree', 'add', '-q', worktreePath, 'feat/squashed'])
    writeFileSync(join(worktreePath, 'wip.txt'), 'work in progress\n')

    const res = runPrune(sandbox, ['--apply'])
    assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
    assert(existsSync(worktreePath), '有未提交改动的 worktree 不应被 --force 抹掉')
    assert(
      existsSync(join(worktreePath, 'wip.txt')),
      '未提交的 WIP 文件被抹掉了——这正是要防的不可逆丢失',
    )
    assert(res.stdout.includes('有未提交改动'), `应报告保留了 dirty worktree：\n${res.stdout}`)
    // 分支也必须保留：worktree 占着它时 `git branch -D` 会失败；而且 WIP 就挂在那个
    // 检出上，删掉分支引用等于把「这条 WIP 属于谁」也一起清掉。
    assert(
      localBranches(sandbox).includes('feat/squashed'),
      'dirty worktree 对应的本地分支不应被删',
    )
  })

  // `.gitignore` 必须在主仓库里已提交（见 templateFor）：在 worktree 现场写会让它自己
  // 以 `??` 出现在 status 里，用例就变成测「有未跟踪文件」，测不到「只有被忽略文件」。
  test('--apply · worktree 只有被忽略文件时也保留', { seed: true }, (sandbox) => {
    const worktreePath = join(sandbox.root, 'wt-ignored')
    git(sandbox.repo, ['worktree', 'add', '-q', worktreePath, 'feat/squashed'])
    mkdirSync(join(worktreePath, 'node_modules', 'local-pkg'), { recursive: true })
    writeFileSync(join(worktreePath, 'node_modules', 'local-pkg', 'index.js'), 'local\n')
    writeFileSync(join(worktreePath, '.env.production'), 'SECRET=1\n')

    const res = runPrune(sandbox, ['--apply'])
    assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
    assert(existsSync(worktreePath), 'worktree 有被忽略文件，不应被 --force 抹掉')
    assert(
      existsSync(join(worktreePath, '.env.production')),
      '.env.production 被抹掉了——gitignore 的文件 git 里没有副本',
    )
  })

  test('--no-fetch · 不跑 git fetch 也能盘点', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox, ['--no-fetch'])
    assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
    assert(
      statusOf(res.stdout, 'feat/merged') === 'merged',
      `离线盘点仍应判定已合并，实际输出：${res.stdout}`,
    )
  })

  // 陈旧的 origin/* 会让「已合并」判定失真，而 push --delete 删的是真远端。
  // 离线盘点的正确用法是「看表」，不是「顺手删远端」。
  test('--no-fetch · 仍禁用远端删除（引用可能陈旧）', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox, ['--no-fetch', '--apply'])
    assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
    assert(remoteBranches(sandbox).includes('origin/feat/squashed'), '--no-fetch 不应删远端分支')
    assert(
      !res.stdout.includes('git push origin --delete feats'),
      `--no-fetch 不应列出远端删除命令：\n${res.stdout}`,
    )
    assert(res.stdout.includes('远端删除已禁用'), `应说明远端删除被禁用：\n${res.stdout}`)
  })

  // 同名两边分叉：本地停在已合并点、远端被追加了未合并提交。只按本地判一次状态会把
  // 远端那条未合并提交一起删掉——这是真实误删，不只是少删（复审 P0）。
  test('同名单边落地 · 本地已合并、远端被追加提交时不删任何一边', { seed: true }, (sandbox) => {
    const res = runPrune(sandbox, ['--apply'])
    assert(res.status === 0, `期望退出码 0，实际 ${res.status}\n${res.stderr}`)
    assert(
      statusOf(res.stdout, 'feat/diverged') === 'HAS-UNIQUE-CONTENT',
      `两边状态不同应降级为 HAS-UNIQUE-CONTENT，实际 ${statusOf(
        res.stdout,
        'feat/diverged',
      )}\n${res.stdout}`,
    )
    assert(
      localBranches(sandbox).includes('feat/diverged'),
      '本地已合并但远端有未合并提交时，本地分支也不应删除',
    )
    assert(
      remoteBranches(sandbox).includes('origin/feat/diverged'),
      '远端那条未合并提交被删了——这正是 P0 回归形态',
    )

    // worktree 与分支走同一判据：分支因两边状态不同被保留时，worktree 也不能被列进
    // 待清理清单。只断言目录还在会漏——`landed_count` 为 0 时脚本提前退出，目录本来
    // 就不会被碰。要看的是它是否出现在待清理报告里。
    const worktreePath = join(sandbox.root, 'wt-diverged')
    git(sandbox.repo, ['worktree', 'add', '-q', worktreePath, 'feat/diverged'])
    const again = runPrune(sandbox, ['--apply'])
    assert(again.status === 0, `期望退出码 0，实际 ${again.status}\n${again.stderr}`)
    assert(existsSync(worktreePath), '分支被降级保留时，它的 worktree 也不应被拆掉')
    assert(
      !again.stdout.includes('worktree 待清理'),
      `分支已降级为 HAS-UNIQUE-CONTENT，worktree 不应进入待清理清单：\n${again.stdout}`,
    )
  })

  // #537：远端删除失败清单用 `grep -qx "$branch"` 比较时分支名会被当成正则，含 `.` 等
  // 元字符会误匹配另一个分支名，把远端已删干净的本地分支错误保留。必须固定字符串整行匹配。
  test('--apply · 远端失败分支名含正则元字符时不误保留其他分支', { seed: true }, (sandbox) => {
    git(sandbox.repo, ['checkout', '-q', '-b', 'feat/a.b'])
    commitFile(sandbox.repo, 'dot.txt', 'dot\n', 'feat: dot branch')
    git(sandbox.repo, ['checkout', '-q', 'dev'])
    git(sandbox.repo, ['merge', '-q', '--no-ff', '-m', 'merge feat/a.b', 'feat/a.b'])

    git(sandbox.repo, ['checkout', '-q', '-b', 'feat/axb'])
    commitFile(sandbox.repo, 'axb.txt', 'axb\n', 'feat: axb branch')
    git(sandbox.repo, ['checkout', '-q', 'dev'])
    git(sandbox.repo, ['merge', '-q', '--no-ff', '-m', 'merge feat/axb', 'feat/axb'])
    git(sandbox.repo, ['push', '-q', 'origin', 'dev', 'feat/a.b', 'feat/axb'])

    // 只拒绝删除 feat/axb；feat/a.b 正常删除。若 `grep -qx "feat/a.b"` 把 `.` 当通配符，
    // 它会匹配到失败清单里的 feat/axb，导致本地 feat/a.b 被错误保留。
    const hook = join(sandbox.origin, 'hooks/pre-receive')
    mkdirSync(dirname(hook), { recursive: true })
    writeFileSync(
      hook,
      `#!/usr/bin/env bash
while read -r old new ref; do
  if [ "$ref" = "refs/heads/feat/axb" ]; then
    printf 'reject delete feat/axb\\n' >&2
    exit 1
  fi
done
`,
      'utf8',
    )
    chmodSync(hook, 0o755)

    const res = runPrune(sandbox, ['--apply'])
    assert(
      res.status !== null && res.status !== 0,
      `远端删除失败应非零退出，实际 ${res.status}\n${res.stderr}`,
    )
    assert(
      res.stdout.includes('本地分支保留（远端删除失败）：feat/axb'),
      `应保留远端删除失败的 feat/axb：\n${res.stdout}`,
    )
    const local = localBranches(sandbox)
    assert(local.includes('feat/axb'), '远端删除失败的 feat/axb 本地应保留')
    assert(!local.includes('feat/a.b'), 'feat/a.b 远端已删，本地不应被正则误匹配保留')
    const remote = remoteBranches(sandbox)
    assert(remote.includes('origin/feat/axb'), 'feat/axb 远端删除失败应仍在')
    assert(!remote.includes('origin/feat/a.b'), 'feat/a.b 远端应已删除')
  })

  // 注入用例：把白名单里的 main 拿掉，脚本必须真的会删 main。否则上面那条「main 存活」
  // 断言在恒绿的白名单面前毫无判别力——这正是 2026-12-11 事故能溜过去的原因。
  //
  // 白名单在脚本里出现四次（统计、worktree 判定、本地删除、远端删除），是有意的重复：
  // 删除循环自己必须带字面量，不能靠统计阶段过滤掉的变量。注入必须把四处都拿掉，
  // 否则只改统计阶段时删除循环仍护住 main，用例会「证明」不了白名单。
  test(
    'protection · 白名单漏掉 main 时 main 会被删（证明门禁有判别力）',
    { seed: true },
    (sandbox) => {
      const whitelist = 'main | dev | HEAD)'
      const occurrences = realScriptText.split(whitelist).length - 1
      if (occurrences < 4) {
        throw new Error(
          `scripts/branch-prune.sh 里硬编码白名单 \`${whitelist}\` 只有 ${occurrences} 处（期望 ≥4），注入用例已失效`,
        )
      }
      const mutated = realScriptText.replaceAll(whitelist, 'dev | HEAD)')
      writeFileSync(join(sandbox.repo, 'scripts/branch-prune.sh'), mutated, 'utf8')

      const res = runPrune(sandbox, ['--apply'])
      // 白名单失效后 main 会进候选，被真正删除。裸仓库 HEAD 已钉在 dev（见 templateFor），
      // 所以 `origin/main` 不在 denyDeleteCurrent 的保护里，本地 main 也会跟着消失。
      assert(
        res.stdout.includes('git push origin --delete -- main'),
        `main 已从白名单漏掉却没被列为可删，说明保护断言测不到白名单\n${res.stdout}`,
      )
      assert(
        !localBranches(sandbox).includes('main'),
        `白名单失效后本地 main 应被删除，说明删除路径没走到\n${res.stdout}`,
      )
    },
  )

  if (failures.length) {
    console.error('branch-prune 离线自测失败：')
    for (const failure of failures) console.error(`  - ${failure}`)
    process.exit(1)
  }

  console.log(`branch-prune self-test ok (${passed} cases)`)
}

// 末尾调度：见文件顶部 assertWhitelistGuard 的注释。
if (process.env.BRANCH_PRUNE_SELFTEST_GUARDS_ONLY === '1') assertWhitelistGuard()
else runAll()
