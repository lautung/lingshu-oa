#!/usr/bin/env node
// 门禁自测：证明每个 check 脚本在违规出现时真的会红，而不是恒绿。
//
// 为什么需要：`check-*.mjs` 的「能变红」一直靠人肉临时验证，而人肉样本天然偏向
// 主流文件类型。#314 的零容忍门禁就是这样漏掉 Makefile/.env.example 的——
// 验证时用了 .md，恰好绕过盲区，门禁绿了但漏检真实存在。
//
// 做法：在 mktemp 隔离工作副本里对每个 check 注入一处已知违规 -> 断言退出码非零 ->
// 还原临时副本里的文件。真实工作区全程只读，不会留下注入内容（#536）。
// 需要 git 暂存区的用例（符号链接）仍在独立临时仓库里自建。
import { execFileSync, spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import {
  chmodSync,
  closeSync,
  copyFileSync,
  existsSync,
  lstatSync,
  mkdirSync,
  mkdtempSync,
  openSync,
  readFileSync,
  readdirSync,
  readlinkSync,
  rmSync,
  symlinkSync,
  unlinkSync,
  writeFileSync,
} from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const TMP_PREFIX = 'lingshu-self-test-checks-'
const LOCK_PATH = join(
  tmpdir(),
  `${TMP_PREFIX}${createHash('sha1').update(root).digest('hex').slice(0, 12)}.lock`,
)

// 屏蔽父进程（如 git hook）传入的仓库定位变量，避免临时副本里的 git 命令串到真实仓库。
const BASE_ENV = { ...process.env }
delete BASE_ENV.GIT_DIR
delete BASE_ENV.GIT_INDEX_FILE
delete BASE_ENV.GIT_WORK_TREE

let isolatedRoot = null
let lockHeld = false
let cleaned = false

function readLockFile() {
  try {
    return JSON.parse(readFileSync(LOCK_PATH, 'utf8'))
  } catch {
    return null
  }
}

function isProcessAlive(pid) {
  if (!Number.isInteger(pid) || pid <= 0) return false
  try {
    process.kill(pid, 0)
    return true
  } catch (error) {
    return error.code === 'EPERM'
  }
}

function cleanup() {
  if (cleaned) return
  cleaned = true
  if (isolatedRoot) {
    rmSync(isolatedRoot, { recursive: true, force: true })
    isolatedRoot = null
  }
  if (lockHeld) {
    try {
      unlinkSync(LOCK_PATH)
    } catch (error) {
      if (error.code !== 'ENOENT') throw error
    }
    lockHeld = false
  }
}

function acquireLock() {
  for (let attempt = 0; attempt < 2; attempt += 1) {
    try {
      const fd = openSync(LOCK_PATH, 'wx')
      writeFileSync(fd, JSON.stringify({ pid: process.pid, root, tempRoot: null }))
      closeSync(fd)
      lockHeld = true
      return
    } catch (error) {
      if (error.code !== 'EEXIST') throw error
      const existing = readLockFile()
      if (existing && isProcessAlive(existing.pid)) {
        throw new Error(
          `另一个门禁自测正在运行（pid=${existing.pid}，锁 ${LOCK_PATH}）：等待其结束后再试`,
          { cause: error },
        )
      }
      // 上一个进程被 SIGKILL 时来不及清理：回收它登记的临时副本与锁。
      if (
        typeof existing?.tempRoot === 'string' &&
        existing.tempRoot.startsWith(join(tmpdir(), TMP_PREFIX))
      ) {
        rmSync(existing.tempRoot, { recursive: true, force: true })
      }
      try {
        unlinkSync(LOCK_PATH)
      } catch (unlinkError) {
        if (unlinkError.code !== 'ENOENT') throw unlinkError
      }
    }
  }
  throw new Error(`无法获取门禁自测锁：${LOCK_PATH}`)
}

// 递归列出快照树里的受控文件：pre-commit 在只含暂存区 index 内容的临时快照树里执行
// verify:static，快照树没有 .git，git ls-files 必然报 not a git repository；此时快照里除
// 链接进来的 web/node_modules 之外都是暂存区文件，排除 node_modules/.git 后即受控清单。
function walkControlledFiles(directory, base = directory, files = []) {
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    if (entry.name === '.git' || entry.name === 'node_modules') continue
    const abs = join(directory, entry.name)
    if (entry.isDirectory()) {
      walkControlledFiles(abs, base, files)
    } else if (entry.isFile() || entry.isSymbolicLink()) {
      files.push(relative(base, abs).split('\\').join('/'))
    }
  }
  return files.sort()
}

function listControlledFiles() {
  if (!existsSync(join(root, '.git'))) {
    return walkControlledFiles(root)
  }
  const list = execFileSync(
    'git',
    ['ls-files', '-z', '--cached', '--others', '--exclude-standard'],
    { cwd: root, encoding: 'utf8', env: BASE_ENV },
  )
  return [...new Set(list.split('\0').filter(Boolean))]
}

function createIsolatedCopy() {
  const files = listControlledFiles()
  const dir = mkdtempSync(join(tmpdir(), TMP_PREFIX))
  isolatedRoot = dir
  for (const file of files) {
    const src = resolve(root, file)
    let stat
    try {
      stat = lstatSync(src)
    } catch {
      continue
    }
    const dest = resolve(dir, file)
    mkdirSync(dirname(dest), { recursive: true })
    if (stat.isSymbolicLink()) {
      symlinkSync(readlinkSync(src), dest)
    } else if (stat.isFile()) {
      copyFileSync(src, dest)
      chmodSync(dest, stat.mode)
    } else if (stat.isDirectory()) {
      mkdirSync(dest, { recursive: true })
    }
  }
  // check-legacy-terms 用 git ls-files 取受控文件；临时副本重建同集合的干净 index。
  execFileSync('git', ['init', '-q'], { cwd: dir, env: BASE_ENV })
  execFileSync('git', ['add', '-A'], { cwd: dir, env: BASE_ENV })
  const sourceModules = join(root, 'web', 'node_modules')
  if (!existsSync(sourceModules)) {
    throw new Error('缺少 web/node_modules：先 cd web && npm ci')
  }
  mkdirSync(join(dir, 'web'), { recursive: true })
  symlinkSync(sourceModules, join(dir, 'web', 'node_modules'))
  return dir
}

function recordTempRoot() {
  writeFileSync(LOCK_PATH, JSON.stringify({ pid: process.pid, root, tempRoot: isolatedRoot }))
  lockHeld = true
}

for (const [signal, exitCode] of [
  ['SIGHUP', 129],
  ['SIGINT', 130],
  ['SIGTERM', 143],
]) {
  process.once(signal, () => {
    cleanup()
    process.exit(exitCode)
  })
}
process.once('exit', cleanup)

function run(script, env = {}) {
  const result = spawnSync(process.execPath, [resolve(isolatedRoot, script)], {
    cwd: isolatedRoot,
    encoding: 'utf8',
    env: { ...BASE_ENV, ...env },
  })
  const stdout = `${result.stdout ?? ''}${result.stderr ?? ''}`
  return { code: result.status, stdout }
}

// 把 file 的内容换成 mutate(原文)，跑 script 断言红，最后还原临时副本里的文件。
// 所有「就地改写一个文件」的用例都走这一条骨架：追加只是 mutate 的一个特例。
function expectRed({ name, script, file, mutate, expectPattern, redMessage, env }) {
  const path = resolve(isolatedRoot, file)
  const original = readFileSync(path)
  try {
    const next = mutate(original.toString('utf8'))
    if (next == null) return `✗ ${name}：fixture 未命中目标内容，用例已失效`
    writeFileSync(path, next)
    const { code, stdout } = run(script, env)
    if (code === 0) {
      return `✗ ${name}：${redMessage ?? `注入违规后 ${script} 仍然通过（门禁形同虚设）`}`
    }
    if (expectPattern && !expectPattern.test(stdout)) {
      return `✗ ${name}：${script} 变红但未指名注入点（期望匹配 ${expectPattern}）\n${stdout.slice(0, 400)}`
    }
    return null
  } finally {
    writeFileSync(path, original)
  }
}

// 在临时副本里新增一个探针文件、跑 script 断言红、无论如何都删掉。
// 为什么需要这条骨架：「白名单按完整路径而非前缀匹配」只能用一个**与白名单项同词干**
// 的文件证伪——目录里现成的文件都不同词干，落在它们上面的样本对「去扩展名后 startsWith」
// 这种错误实现照样会红，等于测不到它声称的缺陷（#414 评审）。
function expectRedOnNewFile({ name, script, file, content, expectPattern, redMessage }) {
  const path = resolve(isolatedRoot, file)
  try {
    if (existsSync(path)) return `✗ ${name}：探针文件 ${file} 已存在，拒绝覆盖`
    writeFileSync(path, content)
    const { code, stdout } = run(script)
    if (code === 0) {
      return `✗ ${name}：${redMessage ?? `注入违规后 ${script} 仍然通过（门禁形同虚设）`}`
    }
    if (expectPattern && !expectPattern.test(stdout)) {
      return `✗ ${name}：${script} 变红但未指名注入点（期望匹配 ${expectPattern}）\n${stdout.slice(0, 400)}`
    }
    return null
  } finally {
    rmSync(path, { force: true })
  }
}

// 合法样本必须仍然绿：防止放宽正则时把正常写法误伤。
function expectGreenSample({ name, script, file, mutate }) {
  const path = resolve(isolatedRoot, file)
  const original = readFileSync(path)
  try {
    const next = mutate(original.toString('utf8'))
    if (next == null || next === original.toString('utf8')) {
      return `✗ ${name}：fixture 未命中目标内容，用例已失效`
    }
    writeFileSync(path, next)
    const { code, stdout } = run(script)
    if (code !== 0) {
      return `✗ ${name}：合法样本导致 ${script} 失败\n${stdout.slice(0, 400)}`
    }
    return null
  } finally {
    writeFileSync(path, original)
  }
}

// 先确认基线是绿的：红基线下「注入后还是红」证明不了任何事。
function expectGreen({ name, script }) {
  const { code, stdout } = run(script)
  if (code !== 0) {
    return `✗ ${name}：基线不是绿的，自测前提不成立\n${stdout.slice(0, 400)}`
  }
  return null
}

const cases = [
  {
    // #314 的实测盲区：无扩展名与点开头的文件都不在旧白名单里。
    // 这两个样本必须留在用例中，否则同一类回归会静默复发。
    //
    // 旧词用拼接构造而不是字面量：本文件本身也受零容忍门禁扫描，
    // 写字面量会让门禁正确地拦下自测脚本自己。
    name: '零容忍门禁 · Makefile（无扩展名）',
    script: 'scripts/check-legacy-terms.mjs',
    file: 'Makefile',
    mutate: (text) => `${text}\n# ${['gui', 'gu-oa'].join('')}\n`,
    expectPattern: /Makefile:\d+/,
  },
  {
    name: '零容忍门禁 · .env.example（点开头）',
    script: 'scripts/check-legacy-terms.mjs',
    file: '.env.example',
    mutate: (text) => `${text}\nSELF_TEST_LEGACY=${['gui', 'gu_oa'].join('')}_probe\n`,
    expectPattern: /\.env\.example:\d+/,
  },
  {
    // #319 复审补充：删掉 @author 豁免后，裸课程组织名曾整条绕过门禁。
    // 字面量同样用拼接构造，否则本文件会被自己的门禁拦下。
    name: `零容忍门禁 · 裸 ${['at', 'guigu'].join('')}（@author 形态）`,
    script: 'scripts/check-legacy-terms.mjs',
    file: 'Makefile',
    mutate: (text) => `${text}\n# @author ${['at', 'guigu'].join('')}\n`,
    expectPattern: /课程组织名/,
  },
  {
    // #319 复审补充：旧词曾以全大写形态出现，逐条枚举形态会漏。
    name: '零容忍门禁 · 全大写旧仓库名',
    script: 'scripts/check-legacy-terms.mjs',
    file: 'Makefile',
    mutate: (text) => `${text}\nX=${['GUI', 'GU-OA'].join('')}\n`,
    expectPattern: /旧仓库名/,
  },
  {
    // #319 实际事故：web/node_modules 被提交成指向本机路径的符号链接，
    // 而 `statSync().isFile()` 对目录链接返回 false，门禁整条链接都没看。
    // 用例在临时 git 仓库里自建，不碰真实暂存区（见下方 legacy-symlink 分支）。
    name: '零容忍门禁 · 符号链接目标（node_modules 事故）',
    script: 'scripts/check-legacy-terms.mjs',
    special: 'legacy-symlink',
  },
  {
    // package.json 是 JSON，字符串追加会破坏语法，所以走正则替换而不是 append。
    name: 'Playwright 版本一致性',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/package.json',
    mutate: (text) => {
      const next = text.replace(/("@playwright\/test":\s*")[^"]+(")/, '$1^1.64.0$2')
      return next === text ? null : next
    },
    redMessage: '版本改为范围区间后仍然通过',
    expectPattern: /精确版本/,
  },
  {
    // #326 事故形态：只改 Dockerfile 基础镜像，CI 全绿（没有 engine-strict）。
    // 注入点必须容忍构建阶段的 `--platform=$BUILDPLATFORM` 前缀（#430），否则这条用例
    // 在改动落地后 fixture 不再命中，会以「用例已失效」静默失去判别力。
    name: 'Node 版本一致性 · Dockerfile 基础镜像',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/Dockerfile',
    mutate: (text) =>
      /^FROM\s+(?:--platform=\S+\s+)?node:\d+\.\d+/m.test(text)
        ? text.replace(/^(FROM\s+(?:--platform=\S+\s+)?node:)\d+\.\d+/m, '$126.13')
        : null,
    redMessage: 'Dockerfile 镜像版本改掉后仍然通过',
    expectPattern: /web\/Dockerfile/,
  },
  {
    // workflow 的 node-version 是 setup-node 真正装的版本，与 engines 分叉后
    // 本地/CI 会跑在不同 Node 上。
    name: 'Node 版本一致性 · workflow node-version',
    script: 'web/scripts/check-test-tooling.mjs',
    file: '.github/workflows/ci.yml',
    mutate: (text) => {
      const next = text.replace(/node-version:\s*['"]?[0-9][0-9.]*['"]?/, 'node-version: 24.0.0')
      return next === text ? null : next
    },
    redMessage: 'workflow node-version 改掉后仍然通过',
    expectPattern: /node-version 不一致/,
  },
  {
    // engines 是声明的运行时范围，被别人改窄/改宽同样要拦。
    name: 'Node 版本一致性 · package.json engines',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/package.json',
    mutate: (text) => {
      const next = text.replace(/("node":\s*)"\^?[0-9][0-9.]*"/, '$1"^24.0.0"')
      return next === text ? null : next
    },
    redMessage: 'engines.node 改掉后仍然通过',
    expectPattern: /node-version 不一致/,
  },
  {
    // #613 T02：.nvmrc 与 engines 分叉会让本地 Nx 跑在另一版 Node 上。
    name: 'Node 版本一致性 · .nvmrc',
    script: 'web/scripts/check-test-tooling.mjs',
    file: '.nvmrc',
    mutate: (text) => {
      const next = text.replace(/22\.24\.0/, '22.20.0')
      return next === text ? null : next
    },
    redMessage: '.nvmrc 改掉后仍然通过',
    expectPattern: /\.nvmrc/,
  },
  {
    // 根 package.json 的 engines 与 web 侧分叉同样要拦。
    name: 'Node 版本一致性 · 根 package.json engines',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'package.json',
    mutate: (text) => {
      const next = text.replace(/("node":\s*)"\^?22\.24\.0"/, '$1"^22.20.0"')
      return next === text ? null : next
    },
    redMessage: '根 package.json engines 改掉后仍然通过',
    expectPattern: /package\.json engines/,
  },
  {
    // 防呆：某个用 setup-node 的 workflow 漏写 node-version 时必须报漂移，
    // 而不是被别处的引用掩盖、静默通过。删掉 regression.yml 里全部 3 处即可。
    name: 'Node 版本一致性 · node-version 全部缺失',
    script: 'web/scripts/check-test-tooling.mjs',
    file: '.github/workflows/regression.yml',
    mutate: (text) => {
      const next = text.replace(/^\s*node-version:\s*['"]?[0-9][0-9.]*['"]?\n/gm, '')
      return next === text ? null : next
    },
    redMessage: 'node-version 被删光后仍然通过（防呆失效）',
    expectPattern: /（缺失）/,
  },
  {
    // #327 事故形态：CI 测 JDK 21，容器构建/运行却换到别的 JDK。
    name: 'JDK 版本一致性 · Dockerfile 构建阶段',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'server/lingshu-oa-server/Dockerfile',
    mutate: (text) => {
      // 同 #326 那条：构建阶段眼下带 --platform=$BUILDPLATFORM，注入点要容忍它。
      const next = text.replace(
        /^(FROM\s+(?:--platform=\S+\s+)?maven:\S*?eclipse-temurin-)\d+/m,
        '$127',
      )
      return next === text ? null : next
    },
    redMessage: 'Dockerfile 构建阶段 JDK 改掉后仍然通过',
    expectPattern: /构建阶段/,
  },
  {
    // 只钉构建阶段会漏掉「编译用 21、运行在别的 JDK」这一半，运行阶段单独验证。
    name: 'JDK 版本一致性 · Dockerfile 运行阶段',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'server/lingshu-oa-server/Dockerfile',
    mutate: (text) => {
      const next = text.replace(/^FROM\s+eclipse-temurin:\d+/m, 'FROM eclipse-temurin:24')
      return next === text ? null : next
    },
    redMessage: 'Dockerfile 运行阶段 JDK 改掉后仍然通过',
    expectPattern: /运行阶段/,
  },
  {
    // #430 事故形态：两个 platforms 都写回单平台。发出这条 Release 的 CI 仍是绿的，
    // arm64 宿主拉镜像时才报 no matching manifest。改一处不够——另一处仍然是对的，
    // 门禁必须按「每一处」判，而不是「有一处对就算过」。
    name: '发布平台 · platforms 回落单架构',
    script: 'web/scripts/check-test-tooling.mjs',
    file: '.github/workflows/release.yml',
    mutate: (text) => {
      const next = text.replace(/platforms:\s*linux\/amd64,linux\/arm64/, 'platforms: linux/amd64')
      return next === text ? null : next
    },
    redMessage: 'platforms 回落成单架构后仍然通过',
    expectPattern: /\.github\/workflows\/release\.yml:\d+/,
  },
  {
    // 只改后端那一处、前端留着多架构：证明门禁是逐处校验而不是只看第一处。
    name: '发布平台 · 仅后端回落单架构',
    script: 'web/scripts/check-test-tooling.mjs',
    file: '.github/workflows/release.yml',
    mutate: (text) => {
      const next = text.replace(
        /(server\/lingshu-oa-server\/Dockerfile[\s\S]*?platforms:)\s*linux\/amd64,linux\/arm64/,
        '$1 linux/amd64',
      )
      return next === text ? null : next
    },
    redMessage: '只有后端 platforms 回落时仍然通过（门禁没逐处校验）',
    expectPattern: /\.github\/workflows\/release\.yml:\d+/,
  },
  {
    // 不钉 $BUILDPLATFORM 时 platforms 依然是对的、CI 也绿，只是 Maven 整个在 QEMU 里跑。
    // 这是「慢到超时」这一类的静默回归，只能靠静态断言拦。
    name: '发布平台 · 构建阶段没钉 BUILDPLATFORM',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'server/lingshu-oa-server/Dockerfile',
    mutate: (text) => {
      const next = text.replace(/^FROM\s+--platform=\$BUILDPLATFORM\s+/m, 'FROM ')
      return next === text ? null : next
    },
    redMessage: '构建阶段去掉 BUILDPLATFORM 后仍然通过',
    expectPattern: /server\/lingshu-oa-server\/Dockerfile:\d+/,
  },
  {
    // 漏装 QEMU 时 buildx 报的是「no match for platform in manifest」，指向基础镜像，
    // 离真正原因（没装模拟器）很远。这一条把原因钉在门禁里。
    name: '发布平台 · 缺少 setup-qemu',
    script: 'web/scripts/check-test-tooling.mjs',
    file: '.github/workflows/release.yml',
    mutate: (text) => {
      const next = text.replace(/^\s*- uses: docker\/setup-qemu-action@\S+[^\n]*\n/gm, '')
      return next === text ? null : next
    },
    redMessage: '删掉 setup-qemu 后仍然通过',
    expectPattern: /setup-qemu/,
  },
  {
    // 反方向：给运行阶段也钉上 $BUILDPLATFORM（构建阶段保持原样）。此时「构建阶段钉了」
    // 与「某处出现过 $BUILDPLATFORM」都成立，只数出现的门禁会放行；但产物是架构标错的
    // 镜像——manifest 说 arm64，里面装的却是 amd64 的 eclipse-temurin，真跑必崩。
    // 注入只动运行阶段那一行，好让这条用例专测「方向」而不是「漏钉」。
    name: '发布平台 · BUILDPLATFORM 钉到了运行阶段',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'server/lingshu-oa-server/Dockerfile',
    mutate: (text) => {
      const next = text.replace(
        /^FROM\s+eclipse-temurin:/m,
        'FROM --platform=$BUILDPLATFORM eclipse-temurin:',
      )
      return next === text ? null : next
    },
    redMessage: '运行阶段也钉了平台后仍然通过（会产出架构标错的镜像）',
    expectPattern: /运行阶段/,
  },
  {
    name: 'JDK 版本一致性 · workflow java-version',
    script: 'web/scripts/check-test-tooling.mjs',
    file: '.github/workflows/ci.yml',
    mutate: (text) => {
      const next = text.replace(/java-version:\s*['"]?\d+['"]?/, 'java-version: "27"')
      return next === text ? null : next
    },
    redMessage: 'workflow java-version 改掉后仍然通过',
    expectPattern: /java-version 不一致/,
  },
  {
    // 两个属性分居 pom 不同位置，单独改一个也要拦住（否则编译目标与声明脱钩）。
    name: 'JDK 版本一致性 · pom compiler.release 与 java.version 分叉',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'server/pom.xml',
    mutate: (text) => {
      const next = text.replace(
        /(<maven\.compiler\.release>)\d+(<\/maven\.compiler\.release>)/,
        '$127$2',
      )
      return next === text ? null : next
    },
    redMessage: 'compiler.release 与 java.version 分叉后仍然通过',
    expectPattern: /maven\.compiler\.release/,
  },
  {
    name: '设计令牌守卫 · 未定义 --ls-* 引用',
    script: 'web/scripts/check-design-tokens.mjs',
    file: 'web/src/styles/page-primitives.scss',
    mutate: (text) => `${text}\n.ls-self-test-probe { color: var(--ls-undefined-probe); }\n`,
    redMessage: '引用未定义 --ls-* 令牌后 check-design-tokens 仍然通过',
    expectPattern: /page-primitives\.scss:\d+.*--ls-undefined-probe/,
  },
  {
    name: '文档门禁 · 失效相对链接',
    script: 'web/scripts/check-docs.mjs',
    file: 'docs/agents/testing.md',
    mutate: (text) => `${text}\n[broken](missing-self-test-target.md)\n`,
    expectPattern: /docs\/agents\/testing\.md:\d+/,
  },
  {
    // #387 实测：新增 lingshu-oa-expense 模块时漏了 Dockerfile 依赖层的 pom COPY，
    // mvn test 全绿，只有 docker build 才报「Child module ... does not exist」。
    name: '模块地图 · Dockerfile 依赖层漏拷模块 pom',
    script: 'web/scripts/check-module-map.mjs',
    file: 'server/lingshu-oa-server/Dockerfile',
    mutate: (text) => text.replace(/^COPY lingshu-oa-expense\/pom\.xml .*\n/m, ''),
    expectPattern: /COPY lingshu-oa-expense\/pom\.xml/,
  },
  {
    name: 'Shell 门禁 · 变量名后紧跟非 ASCII 字符',
    script: 'web/scripts/check-shell.mjs',
    file: 'scripts/coverage.sh',
    mutate: (text) => `${text}\necho "$repo_root错误"\n`,
    expectPattern: /scripts\/coverage\.sh:\d+/,
  },
  {
    name: 'Shell 门禁 · 仓库根 .mjs ESLint 违规',
    script: 'web/scripts/check-shell.mjs',
    file: 'scripts/coverage-summary.mjs',
    mutate: (text) => `${text}\nconst selfTestUnusedVar = 1\n`,
    expectPattern: /scripts\/coverage-summary\.mjs:\d+/,
  },
  {
    name: '环境变量模板 · 未被消费的多余变量',
    script: 'scripts/check-env-template.mjs',
    file: '.env.example',
    mutate: (text) => `${text}\nSELF_TEST_UNUSED_VAR=1\n`,
    expectPattern: /SELF_TEST_UNUSED_VAR/,
  },
  {
    // #534：模板默认值会随 .env 复制进演示栈与生产编排，慢 SQL 必须默认关闭（生产安全默认）。
    name: '环境变量模板 · 慢 SQL 默认开启',
    script: 'scripts/check-env-template.mjs',
    file: '.env.example',
    mutate: (text) =>
      text.includes('LINGSHU_OA_SQL_SLOW_SQL_ENABLED=false')
        ? text.replace(
            'LINGSHU_OA_SQL_SLOW_SQL_ENABLED=false',
            'LINGSHU_OA_SQL_SLOW_SQL_ENABLED=true',
          )
        : null,
    expectPattern: /LINGSHU_OA_SQL_SLOW_SQL_ENABLED/,
  },
  {
    // #527：演示编排的慢 SQL 默认值也不得脱离 .env.example / 生产默认（false）。
    name: '环境变量模板 · 演示编排慢 SQL 默认开启',
    script: 'scripts/check-env-template.mjs',
    file: 'compose.yaml',
    mutate: (text) =>
      text.includes('LINGSHU_OA_SQL_SLOW_SQL_ENABLED:-false')
        ? text.replace(
            'LINGSHU_OA_SQL_SLOW_SQL_ENABLED:-false',
            'LINGSHU_OA_SQL_SLOW_SQL_ENABLED:-true',
          )
        : null,
    expectPattern: /LINGSHU_OA_SQL_SLOW_SQL_ENABLED/,
  },
  {
    // #534：后端容器里的 localhost 是容器自己；复制 .env 后对象存储端点必须是 compose 服务名。
    name: '环境变量模板 · 对象存储端点指向 localhost',
    script: 'scripts/check-env-template.mjs',
    file: '.env.example',
    mutate: (text) =>
      text.includes('S3_ENDPOINT=http://minio:9000')
        ? text.replace('S3_ENDPOINT=http://minio:9000', 'S3_ENDPOINT=http://localhost:9000')
        : null,
    expectPattern: /S3_ENDPOINT/,
  },
  {
    // #534：模板日志保留份数要与生产编排默认对齐，避免复制模板后把生产日志砍到演示档。
    name: '环境变量模板 · 日志保留份数偏离生产默认',
    script: 'scripts/check-env-template.mjs',
    file: '.env.example',
    mutate: (text) =>
      text.includes('LOG_MAX_FILE=5') ? text.replace('LOG_MAX_FILE=5', 'LOG_MAX_FILE=3') : null,
    expectPattern: /LOG_MAX_FILE/,
  },
  {
    // #534：文档化后端变量必须真的进容器；生产编排漏掉一项就等于 .env 改了不生效。
    name: '环境变量模板 · 后端变量漏透传到生产编排',
    script: 'scripts/check-env-template.mjs',
    file: 'compose.prod.yaml',
    mutate: (text) => {
      const line = '      HIKARI_MAXIMUM_POOL_SIZE: ${HIKARI_MAXIMUM_POOL_SIZE:-25}'
      if (!text.includes(line)) return null
      return text.replace(`${line}\n`, '')
    },
    expectPattern: /HIKARI_MAXIMUM_POOL_SIZE/,
  },
  {
    // 写死容器内地址（而非 ${S3_ENDPOINT:-...}）会让 .env 覆盖对象存储端点静默失效。
    name: '环境变量模板 · 生产编排写死对象存储端点',
    script: 'scripts/check-env-template.mjs',
    file: 'compose.prod.yaml',
    mutate: (text) =>
      text.includes('S3_ENDPOINT: ${S3_ENDPOINT:-http://minio:9000}')
        ? text.replace(
            'S3_ENDPOINT: ${S3_ENDPOINT:-http://minio:9000}',
            'S3_ENDPOINT: http://minio:9000',
          )
        : null,
    expectPattern: /S3_ENDPOINT/,
  },
  {
    // #646：PostgreSQL 无 IFNULL（H2/MySQL 接受），规则 4 改为拦 PG 不接受的方言。
    name: '契约检查 · MyBatis XML IFNULL 函数',
    script: 'scripts/check-contract-assertions.mjs',
    file: 'server/lingshu-oa-process/src/main/java/com/lautung/lingshu/oa/process/mapper/xml/OaProcessMapper.xml',
    mutate: (text) =>
      text.includes('</mapper>')
        ? text.replace(
            '</mapper>',
            `  <select id="selfTestProbe">SELECT IFNULL(amount, 0) FROM oa_process</select>\n</mapper>`,
          )
        : null,
    expectPattern: /MyBatis XML 禁止使用 IFNULL/,
  },
  {
    name: '契约检查 · MyBatis XML 反引号标识符',
    script: 'scripts/check-contract-assertions.mjs',
    file: 'server/lingshu-oa-process/src/main/java/com/lautung/lingshu/oa/process/mapper/xml/OaProcessMapper.xml',
    mutate: (text) =>
      text.includes('</mapper>')
        ? text.replace(
            '</mapper>',
            '  <select id="selfTestProbe">SELECT `id` FROM oa_process</select>\n</mapper>',
          )
        : null,
    expectPattern: /MyBatis XML 禁止使用反引号标识符/,
  },
  {
    name: '契约检查 · MyBatis XML ESCAPE 双反斜杠',
    script: 'scripts/check-contract-assertions.mjs',
    file: 'server/lingshu-oa-process/src/main/java/com/lautung/lingshu/oa/process/mapper/xml/OaProcessMapper.xml',
    mutate: (text) =>
      text.includes('</mapper>')
        ? text.replace(
            '</mapper>',
            "  <select id=\"selfTestProbe\">SELECT 'a' LIKE 'a' ESCAPE '\\\\'</select>\n</mapper>",
          )
        : null,
    expectPattern: /MyBatis XML 禁止使用 ESCAPE 双反斜杠/,
  },
  {
    // #536：规则 1 的正则此前只认 201；201 必须钉 message，否则换一种拒绝理由仍会假绿。
    name: '契约检查 · 规则 1 断言 201 未钉 message',
    script: 'scripts/check-contract-assertions.mjs',
    file: 'server/lingshu-oa-server/src/test/java/com/lautung/lingshu/oa/process/CommonFieldsFillContractTest.java',
    mutate: (text) =>
      `${text}\nclass SelfTestContractRule1Probe {\n    void probe() {\n` +
      `        mockMvc.perform(get("/self-test")).andExpect(jsonPath("$.code").value(201));\n` +
      `    }\n}\n`,
    redMessage: '201 断言未钉 message 后仍然通过',
    expectPattern: /CommonFieldsFillContractTest\.java:\d+ 断言 code=201 但没钉 message/,
  },
  {
    // #536：非 201 的非 200 码也纳入规则：205 只钉 code、不钉 message 也不钉 HTTP status 时无法指认分支。
    name: '契约检查 · 规则 1 断言 205 未钉 message/status',
    script: 'scripts/check-contract-assertions.mjs',
    file: 'server/lingshu-oa-server/src/test/java/com/lautung/lingshu/oa/process/CommonFieldsFillContractTest.java',
    mutate: (text) =>
      `${text}\nclass SelfTestContractRule1Probe205 {\n    void probe() {\n` +
      `        mockMvc.perform(get("/self-test")).andExpect(jsonPath("$.code").value(205));\n` +
      `    }\n}\n`,
    redMessage: '205 断言未钉 message/status 后仍然通过',
    expectPattern:
      /CommonFieldsFillContractTest\.java:\d+ 断言 code=205 但没钉 message 或 HTTP status/,
  },
  {
    // 合法样本必绿：201 同链钉 message 是规则 1 的要求，不能把正常写法误伤。
    name: '契约检查 · 规则 1 合法样本（201 + message）',
    script: 'scripts/check-contract-assertions.mjs',
    greenSample: true,
    file: 'server/lingshu-oa-server/src/test/java/com/lautung/lingshu/oa/process/CommonFieldsFillContractTest.java',
    mutate: (text) =>
      `${text}\nclass SelfTestContractRule1Legal {\n    void probe() {\n` +
      `        mockMvc.perform(get("/self-test"))\n` +
      `                .andExpect(jsonPath("$.code").value(201))\n` +
      `                .andExpect(jsonPath("$.message").value("probe"));\n` +
      `    }\n}\n`,
  },
  {
    // 合法样本必绿：205 文案统一，码 + status().isOk() 已能指认分支（见脚本规则说明）。
    name: '契约检查 · 规则 1 合法样本（205 + status）',
    script: 'scripts/check-contract-assertions.mjs',
    greenSample: true,
    file: 'server/lingshu-oa-server/src/test/java/com/lautung/lingshu/oa/process/CommonFieldsFillContractTest.java',
    mutate: (text) =>
      `${text}\nclass SelfTestContractRule1Legal205 {\n    void probe() {\n` +
      `        mockMvc.perform(get("/self-test"))\n` +
      `                .andExpect(status().isOk())\n` +
      `                .andExpect(jsonPath("$.code").value(205));\n` +
      `    }\n}\n`,
  },
  {
    // #536：规则 2 反向自证：控制器把 MyBatis 实体当 @RequestBody 必须红。
    name: '契约检查 · 规则 2 @RequestBody 用了实体',
    script: 'scripts/check-contract-assertions.mjs',
    file: 'server/lingshu-oa-config/src/main/java/com/lautung/lingshu/oa/config/controller/SysConfigController.java',
    mutate: (text) =>
      `${text}\nclass SelfTestContractRule2Probe {\n` +
      `    void probe(@RequestBody SysConfig body) {}\n}\n`,
    redMessage: '控制器用实体做 @RequestBody 后仍然通过',
    expectPattern: /SysConfigController\.java:\d+ @RequestBody 用了实体 SysConfig/,
  },
  {
    // 规则 2 的窄正则曾漏掉带 (required = false)/参数注解的写法，这里钉住它也要红。
    name: '契约检查 · 规则 2 可选 @RequestBody 用实体',
    script: 'scripts/check-contract-assertions.mjs',
    file: 'server/lingshu-oa-config/src/main/java/com/lautung/lingshu/oa/config/controller/SysConfigController.java',
    mutate: (text) =>
      `${text}\nclass SelfTestContractRule2ProbeOptional {\n` +
      `    void probe(@RequestBody(required = false) @Valid SysConfig body) {}\n}\n`,
    redMessage: '可选 @RequestBody 用实体后仍然通过',
    expectPattern: /SysConfigController\.java:\d+ @RequestBody 用了实体 SysConfig/,
  },
  {
    name: '契约检查 · 规则 2 合法样本（vo/*Request）',
    script: 'scripts/check-contract-assertions.mjs',
    greenSample: true,
    file: 'server/lingshu-oa-config/src/main/java/com/lautung/lingshu/oa/config/controller/SysConfigController.java',
    mutate: (text) =>
      `${text}\nclass SelfTestContractRule2Legal {\n` +
      `    void probe(@RequestBody SysConfigSaveRequest body) {}\n}\n`,
  },
  {
    // #536：规则 3 反向自证：*SaveRequest 声明 id 必须红（类体字段扫描）。
    name: '契约检查 · 规则 3 Save 请求体声明 id',
    script: 'scripts/check-contract-assertions.mjs',
    file: 'server/lingshu-oa-model/src/main/java/com/lautung/lingshu/oa/vo/system/SysConfigSaveRequest.java',
    mutate: (text) => {
      const index = text.lastIndexOf('}')
      return index < 0
        ? null
        : `${text.slice(0, index)}\n    private Long id;\n${text.slice(index)}`
    },
    redMessage: 'SaveRequest 声明 id 后仍然通过',
    expectPattern: /SysConfigSaveRequest\.java:\d+ Save 请求体声明了 id/,
  },
  {
    name: '契约检查 · 规则 3 合法样本（无 id 字段）',
    script: 'scripts/check-contract-assertions.mjs',
    greenSample: true,
    file: 'server/lingshu-oa-model/src/main/java/com/lautung/lingshu/oa/vo/system/SysConfigSaveRequest.java',
    mutate: (text) => {
      const index = text.lastIndexOf('}')
      return index < 0
        ? null
        : `${text.slice(0, index)}\n    private String selfTestProbe;\n${text.slice(index)}`
    },
  },
  {
    // #406 事故形态：K12 在 UTC runner 上用进程本地时区算「今天」，业务日 00:00–08:00
    // 与服务端 +08:00 差一天。业务日期模块本身在白名单里，样本必须打在普通 spec 上。
    name: '业务日期门禁 · 进程本地时区推日期',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/tests/api/k-meeting.spec.ts',
    mutate: (text) =>
      `${text}\nconst selfTestDate = new Date()\nvoid selfTestDate.setDate(selfTestDate.getDate() + 1)\n`,
    redMessage: '进程本地时区推日期后仍然通过',
    // 必须指名注入行：只匹配错误头里的固定文案（如 /业务日期/）等于没验证「变红但没点名注入点」。
    expectPattern: /k-meeting\.spec\.ts:\d+/,
  },
  {
    // 同源的第二形态：UTC 日期切片在业务日 00:00–08:00 里是「昨天」，报销侧曾靠侥幸不炸。
    name: '业务日期门禁 · ISO 日期切片',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/tests/api/k-expense.spec.ts',
    mutate: (text) => `${text}\nconst selfTestToday = new Date().toISOString().slice(0, 10)\n`,
    redMessage: 'ISO 日期切片后仍然通过',
    expectPattern: /k-expense\.spec\.ts:\d+/,
  },
  {
    // Prettier（printWidth 100）会把长链折成 `.toISOString()` / `.slice(0, 10)` 两行，
    // 逐行扫会整类漏检；第三个样本保留这个折行形态，防止门禁退化成逐行匹配。
    name: '业务日期门禁 · 折行后的 ISO 日期切片',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/tests/api/k-meeting.spec.ts',
    mutate: (text) =>
      `${text}\nconst selfTestWrappedDay = new Date()\n  .toISOString()\n  .slice(0, 10)\n`,
    redMessage: '折行后的 ISO 日期切片仍然通过',
    expectPattern: /k-meeting\.spec\.ts:\d+/,
  },
  {
    // #409 事故形态：门禁此前只扫 `tests/**`，产品侧（`src/`）照样可以就地写
    // `new Date().getFullYear()` 推「今天」。这条证明扫描范围已扩到 `web/src`。
    name: '业务日期门禁 · src 里的进程本地时区推日期',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/src/config/hr.ts',
    mutate: (text) =>
      `${text}\nexport const selfTestSrcDay = (now: Date): string =>\n  \`\${now.getFullYear()}-\${now.getMonth() + 1}\`\n`,
    redMessage: 'web/src 里用进程本地时区推日期后仍然通过（扫描范围没扩到 src）',
    expectPattern: /src\/config\/hr\.ts:\d+/,
  },
  {
    // 同源第二形态在 src 侧：报销页曾用 `nowLocal().slice(0, 10)`，换成 ISO 切片同样要拦。
    name: '业务日期门禁 · src 里的 ISO 日期切片',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/src/config/expense.ts',
    mutate: (text) =>
      `${text}\nexport const selfTestSrcToday = (now: Date): string => now.toISOString().slice(0, 10)\n`,
    redMessage: 'web/src 里用 ISO 日期切片后仍然通过',
    expectPattern: /src\/config\/expense\.ts:\d+/,
  },
  {
    // 白名单不是黑域：显示契约文件（workbench / monitor-data / user-export）里的本地墙钟
    // 合法，但同目录别的文件写同样的写法仍要红。样本打在非白名单的 `src/config/schedule.ts` 上。
    name: '业务日期门禁 · src 白名单不覆盖同目录其他文件',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/src/config/schedule.ts',
    mutate: (text) =>
      `${text}\nexport const selfTestSrcSetDate = (now: Date): number => {\n  now.setDate(now.getDate() + 1)\n  return now.getTime()\n}\n`,
    redMessage: '非白名单 src 文件里的 setDate 链仍然通过（白名单误放行）',
    expectPattern: /src\/config\/schedule\.ts:\d+/,
  },
  {
    // 时刻分量是同一笔假设的另一半：用浏览器墙钟拼 `HH:mm` 与用本地日期拼「今天」同源，
    // #409 的预约窗口就是这么错的。样本打在非白名单的 `src/config/hr.ts` 上。
    name: '业务日期门禁 · src 里的浏览器墙钟时刻分量',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/src/config/hr.ts',
    mutate: (text) =>
      `${text}\nexport const selfTestSrcClock = (now: Date): string =>\n  \`\${now.getHours()}:\${now.getMinutes()}\`\n`,
    redMessage: 'src 里用浏览器墙钟拼时刻后仍然通过（时刻分量未纳入门禁）',
    expectPattern: /src\/config\/hr\.ts:\d+/,
  },
  {
    // 星期几与「今天」是同一笔假设：把瞬间投影到本地墙钟再 `getDay()`，业务日跨日时
    // 得到的星期会差一天。样本打在非白名单的 `src/config/schedule.ts` 上（#414 评审）。
    name: '业务日期门禁 · src 里按本地墙钟取星期',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/src/config/schedule.ts',
    mutate: (text) =>
      `${text}\nexport const selfTestSrcWeekday = (now: Date): number => now.getDay()\n`,
    redMessage: 'src 里按本地墙钟取星期几后仍然通过（getDay 未纳入门禁）',
    expectPattern: /src\/config\/schedule\.ts:\d+/,
  },
  {
    // 白名单按完整路径而非前缀匹配：`src/config/monitor-data.ts` 在名单里，
    // 同词干的 `src/config/monitor-data-probe.ts` 不能被连带放行。
    //
    // 必须用**同词干**文件才具判别力：写成 `monitor-job.ts`（只共享 `src/config/monitor-`
    // 前缀段）时，`startsWith(去 .ts 的词干)` 这类错误实现照样会红，测不到它声称的缺陷。
    // 仓库里没有现成的同词干文件，所以在运行期造一个探针、finally 删掉（#414 评审）。
    special: 'new-file',
    name: '业务日期门禁 · 白名单按完整路径而非前缀匹配',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/src/config/monitor-data-probe.ts',
    content: `export const selfTestPrefixProbe = (now: Date): number => now.getHours()\n`,
    redMessage: '白名单按词干前缀匹配，把同词干的 monitor-data-probe 也放行了',
    expectPattern: /src\/config\/monitor-data-probe\.ts:\d+/,
  },
  {
    // 打卡页的秒级时钟已改成 `businessClock()`（#409 后续）：写回浏览器墙钟立刻转红，
    // 证明它不再被任何白名单保护。
    name: '业务日期门禁 · 打卡页时钟不再被白名单放行',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'web/src/views/work/my-attendance/index.vue',
    mutate: (text) =>
      // 文件是 .vue，脚本段里加一条读浏览器墙钟的导出即可命中时刻模式。
      text.replace(
        /(<\/script>)/,
        `const selfTestPunchClock = new Date().getHours()\nvoid selfTestPunchClock\n$1`,
      ),
    redMessage: '打卡页写回浏览器墙钟后仍然通过（白名单没摘掉）',
    expectPattern: /src\/views\/work\/my-attendance\/index\.vue:\d+/,
  },
  {
    // #425：分支盘点脚本的 main/dev 保护必须是**硬编码白名单**。把它改成变量过滤、
    // 或者哪天被人「重构」掉一处，`scripts/branch-prune-selftest.mjs` 的 occurrence 断言
    // 会先红——那条断言就是这条注入用例的落点（删掉一处白名单 → 自测报告「只有 3 处」）。
    //
    // 不直接跑 branch-prune.sh --apply：那会真删分支。判别力落在「白名单出现次数」这一
    // 结构上，注入脚本文本即可，不需要真跑删除路径。
    name: '分支盘点 · 硬编码白名单被改掉',
    script: 'scripts/branch-prune-selftest.mjs',
    // 只跑守卫而不是整套沙箱：注入验证只需要「白名单被削弱 → 守卫红」，
    // 整套 10 例要 13 秒，跑两遍（基线 + 注入）会把 verify:static 拖长一倍。
    env: { BRANCH_PRUNE_SELFTEST_GUARDS_ONLY: '1' },
    file: 'scripts/branch-prune.sh',
    mutate: (text) => {
      const hit = 'main | dev | HEAD)'
      return text.includes(hit) ? text.replaceAll(hit, 'dev | HEAD)') : null
    },
    redMessage: '白名单改掉后自测仍然通过（main 保护不再是门禁级）',
    // 必须点名注入点 file:line（docs/agents/testing.md 门禁自测一节）：只匹配固定文案
    // 等于没验证「变红但点名了注入点」。
    expectPattern: /scripts\/branch-prune\.sh:\d+/,
  },
  {
    // #431 的原始状态：父 POM 自身写成开发版字面量，release.yml 的主三元组比较于是
    // 「比了但永远不触发」。这条断言门禁能认出父 POM <version> 被换回字面量。
    name: '版本口径 · 父 POM 自身版本写死',
    script: 'web/scripts/check-version.mjs',
    file: 'server/pom.xml',
    mutate: (text) => {
      const index = text.indexOf('</parent>')
      if (index < 0) return null
      const rest = text
        .slice(index)
        .replace('<version>${revision}</version>', '<version>1.0.0</version>')
      return rest === text.slice(index) ? null : text.slice(0, index) + rest
    },
    redMessage: '父 POM 自身版本写死后仍然通过',
    // 钉住「父 POM 自身」这句文案，而不只是错误头里的固定前缀：只匹配 `server/pom.xml:\d+`
    // 时，任何命中同一文件的其它断言都能让它通过，判别力不足（#431 复审 P3）。
    expectPattern: /server\/pom\.xml:\d+ 父 POM 自身的 <version> 应为/,
  },
  {
    // 模块 POM 的 <parent><version> 写回字面量：这是 101 处硬编码里最容易被「顺手改回去」
    // 的那一类，字面量一旦出现就与 <revision> 分叉。
    name: '版本口径 · 模块 parent 版本写死',
    script: 'web/scripts/check-version.mjs',
    file: 'server/lingshu-oa-common/pom.xml',
    mutate: (text) => {
      const next = text.replace('<version>${revision}</version>', '<version>1.0.0</version>')
      return next === text ? null : next
    },
    redMessage: '模块 parent 版本写死后仍然通过',
    // 行号写成 `:\d+` 而不是写死 `:8`：POM 头部加一行（如新 import）会让写死行号的用例
    // 以「变红但未指名注入点」误红（#431 复审 P3）。
    expectPattern: /lingshu-oa-common\/pom\.xml:\d+.*写死了版本 1\.0\.0/,
  },
  {
    // 模块自己写 project 级 <version> 不落进任何 <parent>/<dependency> 块，是绕过坐标校验
    // 最直接的一条路：该模块 pom.properties 与 ~/.m2 路径会变成 9.9.9，而 release.yml 只读
    // 父 POM 的 <revision>，tag 检查照样通过（#431 复审 P2）。
    name: '版本口径 · 模块自己覆盖 project 版本',
    script: 'web/scripts/check-version.mjs',
    file: 'server/lingshu-oa-monitor/pom.xml',
    mutate: (text) => {
      const anchor = '<artifactId>lingshu-oa-monitor</artifactId>'
      if (!text.includes(anchor)) return null
      return text.replace(anchor, `${anchor}\n    <version>9.9.9</version>`)
    },
    redMessage: '模块自己覆盖 project 版本后仍然通过',
    expectPattern: /lingshu-oa-monitor\/pom\.xml:\d+ 模块自己声明了 <version>（9\.9\.9）/,
  },
  {
    // SNAPSHOT 兜底断言（复审 P3）：上面的坐标断言只认「本项目坐标写死版本」，给一个
    // 非坐标位置（这里挂在 parent 块的 groupId 之外不会命中）用 2.0-SNAPSHOT 形态验证它与
    // 1.0 前缀无关，正是 ADR 承诺的「换成 2.0-SNAPSHOT 一样要红」。
    name: '版本口径 · 非 1.0 前缀的 SNAPSHOT 字面量',
    script: 'web/scripts/check-version.mjs',
    file: 'server/lingshu-oa-dict/pom.xml',
    mutate: (text) => {
      const anchor = '<artifactId>lingshu-oa-dict</artifactId>'
      if (!text.includes(anchor)) return null
      // 挂一个非本项目坐标的 plugin 版本，避开「本项目坐标」与「模块自身 version」两条断言，
      // 只留 SNAPSHOT 兜底来抓它。
      return text.replace(
        '</project>',
        `    <build><plugins><plugin><groupId>example.probe</groupId>` +
          `<artifactId>probe</artifactId><version>2.0-SNAPSHOT</version></plugin></plugins></build>\n</project>`,
      )
    },
    redMessage: '非 1.0 前缀的 SNAPSHOT 字面量仍然通过',
    expectPattern: /lingshu-oa-dict\/pom\.xml:\d+ 残留 SNAPSHOT 字面版本 2\.0-SNAPSHOT/,
  },
  {
    // 兄弟依赖的版本与 parent 分居两个块，单独改依赖那处也要拦住（同一笔版本散在两处）。
    name: '版本口径 · 兄弟依赖版本写死',
    script: 'web/scripts/check-version.mjs',
    file: 'server/lingshu-oa-monitor/pom.xml',
    mutate: (text) => {
      const next = text.replace(
        /(<artifactId>lingshu-oa-common<\/artifactId>\s*<version>)\$\{revision\}(<\/version>)/,
        '$11.0.0$2',
      )
      return next === text ? null : next
    },
    redMessage: '兄弟依赖版本写死后仍然通过',
    expectPattern: /lingshu-oa-monitor\/pom\.xml:\d+.*写死了版本 1\.0\.0/,
  },
  {
    // 抬版本只改了一侧：典型失败形态是只改 web/package.json（旧发版流程的第二步）。
    // 两处不一致必须红，否则 release tag 与后端产物会静默分裂。
    name: '版本口径 · revision 与 package.json 分叉',
    script: 'web/scripts/check-version.mjs',
    file: 'server/pom.xml',
    mutate: (text) => {
      const next = text.replace(/<revision>[^<]*<\/revision>/, '<revision>9.9.9</revision>')
      return next === text ? null : next
    },
    redMessage: 'revision 与 package.json 分叉后仍然通过',
    expectPattern: /<revision> \(9\.9\.9\)/,
  },
  {
    // lockfile 的 version 也要随 package.json 一起抬：`npm ci` 在两者不一致时直接失败，
    // 而失败信息看着像「忘了提交 lock」。注入一处（顶层 version）即可证明它被校验。
    name: '版本口径 · package-lock 版本分叉',
    script: 'web/scripts/check-version.mjs',
    file: 'web/package-lock.json',
    mutate: (text) => {
      const next = text.replace(
        /^(\s*"version":\s*")[^"]*(")/m,
        (_, head, tail) => `${head}0.0.0-probe${tail}`,
      )
      return next === text ? null : next
    },
    redMessage: 'package-lock 版本分叉后仍然通过',
    expectPattern: /package-lock\.json.*不一致/,
  },
  {
    // release.yml 回落到「只警告」形态：这正是 #431 里那段不生效的死代码。
    name: '版本口径 · release.yml 退回只警告',
    script: 'web/scripts/check-version.mjs',
    file: '.github/workflows/release.yml',
    mutate: (text) => {
      const start = text.indexOf('          if revision != version:')
      const end = text.indexOf('          PY', start)
      if (start < 0 || end < 0) return null
      return (
        text.slice(0, start) +
        '          if revision != version:\n' +
        '              print(f"::warning::后端版本 {revision!r} 与 {version!r} 不同")\n' +
        text.slice(end)
      )
    },
    redMessage: 'release.yml 退回只警告后仍然通过',
    expectPattern: /release\.yml:\d+ 版本检查出现 ::warning::/,
  },
  {
    // release.yml 用主三元组比较：1.0.0 与 1.0-SNAPSHOT 前三段相同，于是 #431 那个
    // 「比了但永远不触发」的状态会重新成立。
    name: '版本口径 · release.yml 退回主三元组比较',
    script: 'web/scripts/check-version.mjs',
    file: '.github/workflows/release.yml',
    mutate: (text) => {
      const anchor = '          if revision != version:'
      if (!text.includes(anchor)) return null
      return text.replace(
        anchor,
        '          core = version.split("-", 1)[0]\n          if revision.split("-", 1)[0] != core:',
      )
    },
    redMessage: 'release.yml 退回主三元组比较后仍然通过',
    expectPattern: /按主三元组比较/,
  },
  {
    // #431 复审的 P0：run: 块里写 `${{revision}}`（本意是 ${revision} 字面量）会被 workflow
    // 解析器当成表达式，`revision` 不是合法 named-value，整步在 Python 启动前就失败，
    // 而 check:version / prettier / CI 全绿——缺陷只在打 tag 时暴露。这条钉住新加的
    // expression 上下文门禁。
    name: 'workflow 表达式 · run 块里的未定义命名值',
    script: 'web/scripts/check-test-tooling.mjs',
    file: '.github/workflows/release.yml',
    mutate: (text) => {
      const anchor = 'expected_version = "$" + "{revision}"'
      if (!text.includes(anchor)) return null
      return text.replace(anchor, 'expected_version = "${{\u0072evision}}"')
    },
    redMessage: 'run 块里写入未定义表达式命名值后仍然通过',
    expectPattern: /release\.yml:\d+ 表达式 .*revision/,
  },
  {
    // #461 retro：并发用例用固定毫秒等待证明「被阻塞」在慢机器上会假绿。
    // 注入点选一个已在白名单里的测试文件，证明门禁能在同文件里认出**新增**等待。
    name: '并发固定等待门禁 · 新增 Thread.sleep',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'server/lingshu-oa-server/src/test/java/com/lautung/lingshu/oa/process/CommonFieldsFillContractTest.java',
    mutate: (text) =>
      `${text}\nclass SelfTestFixedWaitProbe {\n    void probe() throws Exception {\n        Thread.sleep(1);\n    }\n}\n`,
    redMessage: '新增 Thread.sleep 后仍然通过（固定等待门禁形同虚设）',
    expectPattern: /CommonFieldsFillContractTest\.java:\d+.*Thread\.sleep\(1\)/,
  },
  {
    // #544：服务端测试用 LocalDateTime.now() 构造时间会跟随进程时区，凌晨窗口跨日
    // 先命中另一条校验。注入点选普通合同测试（非白名单），断言门禁点名到行。
    name: '服务端进程时区门禁 · 新增 LocalDateTime.now()',
    script: 'web/scripts/check-test-tooling.mjs',
    file: 'server/lingshu-oa-server/src/test/java/com/lautung/lingshu/oa/process/CommonFieldsFillContractTest.java',
    mutate: (text) =>
      `${text}\nclass SelfTestLocalNowProbe {\n    void probe() {\n        java.time.LocalDateTime.now();\n    }\n}\n`,
    redMessage: '新增 LocalDateTime.now() 后仍然通过（进程时区门禁形同虚设）',
    expectPattern: /CommonFieldsFillContractTest\.java:\d+ LocalDateTime\.now\(\)/,
  },
]

if (process.argv.slice(2).includes('--list-controlled-files')) {
  for (const file of listControlledFiles()) process.stdout.write(`${file}\n`)
  process.exit(0)
}

const failures = []

try {
  acquireLock()
  createIsolatedCopy()
  recordTempRoot()

  const greenTargets = new Set(cases.map((item) => item.script))
  for (const script of greenTargets) {
    const failure = expectGreen({ name: script, script })
    if (failure) failures.push(failure)
  }

  for (const item of cases) {
    if (item.special === 'legacy-symlink') {
      // 在**临时 git 仓库**里造一条指向旧仓库路径的符号链接并 git add，再跑门禁。
      // 门禁的 root 相对自身文件解析，所以这里复制脚本本身到临时仓库再跑。
      const tmp = mkdtempSync(join(tmpdir(), 'self-test-legacy-'))
      try {
        execFileSync('git', ['init', '-q'], { cwd: tmp, env: BASE_ENV })
        mkdirSync(join(tmp, 'scripts'))
        const scriptCopy = join(tmp, 'scripts', 'check-legacy-terms.mjs')
        copyFileSync(resolve(isolatedRoot, item.script), scriptCopy)
        const linkRel = 'legacy-link'
        symlinkSync(
          `/Users/nobody/${['gui', 'gu-oa'].join('')}/web/node_modules`,
          join(tmp, linkRel),
        )
        execFileSync('git', ['add', '-f', linkRel], {
          cwd: tmp,
          env: BASE_ENV,
        })
        const result = spawnSync(process.execPath, [scriptCopy], {
          cwd: tmp,
          env: BASE_ENV,
          encoding: 'utf8',
        })
        const stdout = `${result.stdout ?? ''}${result.stderr ?? ''}`
        if (result.status === 0) {
          failures.push(`✗ ${item.name}：指向旧仓库路径的符号链接未被拦下`)
        } else if (!/符号链接目标含旧品牌词/.test(stdout)) {
          failures.push(`✗ ${item.name}：变红但未指名符号链接目标\n${stdout.slice(0, 400)}`)
        }
      } catch (error) {
        failures.push(`✗ ${item.name}：用例自身失败 —— ${error.message}`)
      } finally {
        rmSync(tmp, { recursive: true, force: true })
      }
      continue
    }
    if (item.special === 'new-file') {
      const failure = expectRedOnNewFile(item)
      if (failure) failures.push(failure)
      continue
    }
    if (item.greenSample) {
      const failure = expectGreenSample(item)
      if (failure) failures.push(failure)
      continue
    }
    const failure = expectRed(item)
    if (failure) failures.push(failure)
  }
} catch (error) {
  failures.push(`✗ 门禁自测无法启动：${error.message}`)
} finally {
  cleanup()
}

if (failures.length) {
  console.error('门禁自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

const injectionCount = cases.filter((item) => !item.greenSample).length
const greenSampleCount = cases.length - injectionCount
console.log(
  `check self-test ok (${injectionCount} injection cases, ${greenSampleCount} legal samples, ` +
    `${new Set(cases.map((item) => item.script)).size} baselines green, isolated copy cleaned)`,
)
