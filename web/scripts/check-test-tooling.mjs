import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { dirname, extname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const pkg = JSON.parse(readFileSync(join(root, 'package.json'), 'utf8'))
const vitest = pkg.devDependencies?.vitest
const coverage = pkg.devDependencies?.['@vitest/coverage-v8']

if (!vitest || !coverage) {
  console.error('vitest 与 @vitest/coverage-v8 必须同时存在于 devDependencies')
  process.exit(1)
}

if (vitest !== coverage) {
  console.error(`@vitest/coverage-v8 (${coverage}) 必须与 vitest (${vitest}) 同版本`)
  process.exit(1)
}

// #315：CI 跑在官方 Playwright 镜像里，镜像 tag 的版本必须与本地依赖精确一致，
// 否则浏览器二进制与测试框架错配，症状是跑到一半才炸（或是更难查的 selector 差异）。
// 依赖侧必须是精确版本：`^1.64.0` 允许装到 1.65，镜像却还是 1.64。
const playwrightPkg = pkg.devDependencies?.['@playwright/test']
const playwrightExact = /^\d+\.\d+\.\d+$/

if (!playwrightPkg) {
  console.error('devDependencies 缺少 @playwright/test')
  process.exit(1)
}

if (!playwrightExact.test(playwrightPkg)) {
  console.error(
    `@playwright/test 必须是精确版本（如 1.64.0），实际为 ${playwrightPkg}：` +
      'CI 的 Playwright 容器 tag 无法跟随范围版本（#315）',
  )
  process.exit(1)
}

// 扫全部 workflow，而不是硬编码文件名清单：新增 workflow 引用容器时同样要校验，
// 硬编码清单会让新文件天然绕过门禁。release.yml 之类不引用容器的文件扫到 0 个引用不影响。
const workflowsDir = resolve(root, '..', '.github', 'workflows')
const workflowFiles = readdirSync(workflowsDir)
  .filter((name) => name.endsWith('.yml') || name.endsWith('.yaml'))
  .sort()

if (workflowFiles.length === 0) {
  console.error(`没有在 ${workflowsDir} 找到任何 workflow`)
  process.exit(1)
}

const CONTAINER_IMAGE = /mcr\.microsoft\.com\/playwright:v(\d+\.\d+\.\d+)-/g
const containerReferences = []

for (const name of workflowFiles) {
  const text = readFileSync(join(workflowsDir, name), 'utf8')
  for (const match of text.matchAll(CONTAINER_IMAGE)) {
    containerReferences.push({ file: name, version: match[1] })
  }
}

// 找不到任何容器引用说明流水线漂了：Playwright 容器应当至少在一个 workflow 里出现。
if (containerReferences.length === 0) {
  console.error(
    `没有任何 workflow 引用 mcr.microsoft.com/playwright:v<version>- 容器：` +
      `流水线已不再用官方镜像，请同步更新本检查（#315）`,
  )
  process.exit(1)
}

const mismatched = containerReferences.filter((ref) => ref.version !== playwrightPkg)

if (mismatched.length > 0) {
  const detail = mismatched
    .map((ref) => `.github/workflows/${ref.file} → v${ref.version}`)
    .join('\n')
  console.error(
    `@playwright/test (${playwrightPkg}) 与 Playwright 容器 tag 不一致（#315）：\n${detail}`,
  )
  process.exit(1)
}

// Node 版本三处声明必须一致：engines、workflow 的 node-version、web/Dockerfile 的
// node 基础镜像。#326 只改 Dockerfile 到 node:26 时 CI 全绿（没有 engine-strict，
// npm 只发 EBADENGINE 警告），构建运行时与声明的引擎范围就此分叉——同类问题
// #315 的 Playwright 容器 tag 已经有门禁，Node 版本此前没有。
const enginesNode = pkg.engines?.node
const ENGINE_SHAPE = /^\^?(\d+)\.(\d+)\.(\d+)$/
const engineMatch = ENGINE_SHAPE.exec(enginesNode ?? '')

if (!engineMatch) {
  console.error(
    `package.json engines.node 必须是精确三段版本（如 ^22.18.0），实际为 ${enginesNode}`,
  )
  process.exit(1)
}

const engineVersion = `${engineMatch[1]}.${engineMatch[2]}.${engineMatch[3]}`

// node-version 在 workflow 里可能写成裸值或带引号，两种都接受；比较的是完整三段，
// 因为 actions/setup-node 按它装精确版本。
//
// 按「用了 setup-node 的 workflow」逐个校验，而不是全仓库统计引用数：setup-node 一旦
// 存在就必须钉版本，漏写会静默退回 runner 默认 Node，且统计口径下别处的引用会掩盖它。
const SETUP_NODE = /uses:\s*actions\/setup-node@/
const WORKFLOW_NODE_VERSION = /node-version:\s*['"]?([0-9][0-9.]*)['"]?/g
const workflowNodeMismatches = []
const workflowsUsingSetupNode = []

for (const name of workflowFiles) {
  const text = readFileSync(join(workflowsDir, name), 'utf8')
  const declaresSetupNode = SETUP_NODE.test(text)
  const versions = [...text.matchAll(WORKFLOW_NODE_VERSION)].map((match) => match[1])

  if (declaresSetupNode && versions.length === 0) {
    workflowNodeMismatches.push({ file: name, version: '（缺失）' })
    continue
  }
  if (declaresSetupNode) workflowsUsingSetupNode.push(name)

  for (const version of versions) {
    if (version !== engineVersion) {
      workflowNodeMismatches.push({ file: name, version })
    }
  }
}

// 零覆盖说明本检查已看不懂流水线（setup-node 被换成别的 action，或 node-version 改走
// node-version-file）。与 Playwright 那条同一纪律：零引用当漂移，不当通过。
if (workflowsUsingSetupNode.length === 0) {
  console.error(
    '没有任何 workflow 同时使用 actions/setup-node 与 node-version：要么已不用 setup-node，' +
      '要么改用了 node-version-file 等本检查看不懂的形态，请同步更新本检查',
  )
  process.exit(1)
}

if (workflowNodeMismatches.length > 0) {
  const detail = workflowNodeMismatches
    .map((ref) => `.github/workflows/${ref.file} → ${ref.version}`)
    .join('\n')
  console.error(
    `package.json engines.node (${engineVersion}) 与 workflow 的 node-version 不一致：\n${detail}`,
  )
  process.exit(1)
}

// Dockerfile 只用 major.minor（官方镜像不发布带 patch 的 tag），所以比对前两段。
// FROM 与镜像名之间允许插一段 `--platform=...`（#430 给构建阶段钉 $BUILDPLATFORM）：
// 正则若只认紧跟空白，钉了平台后这里会「一个都没匹配到」并按漂移报错。
const dockerfilePath = join(root, 'Dockerfile')
const DOCKER_NODE_IMAGE = /^FROM\s+(?:--platform=\S+\s+)?node:(\d+)\.(\d+)(?:\.\d+)?-/gm
const dockerMatches = [...readFileSync(dockerfilePath, 'utf8').matchAll(DOCKER_NODE_IMAGE)]

if (dockerMatches.length === 0) {
  console.error(
    `web/Dockerfile 没有 FROM node:<major>.<minor>- 基础镜像：流水线已不再用 Node 构建镜像，请同步更新本检查`,
  )
  process.exit(1)
}

const dockerMismatches = dockerMatches.filter(
  (match) => `${match[1]}.${match[2]}` !== `${engineMatch[1]}.${engineMatch[2]}`,
)

if (dockerMismatches.length > 0) {
  const detail = dockerMismatches
    .map((match) => `web/Dockerfile → node:${match[1]}.${match[2]}`)
    .join('\n')
  console.error(
    `package.json engines.node (${engineVersion}) 与 web/Dockerfile 的 Node 镜像不一致（比对 major.minor）：\n${detail}`,
  )
  process.exit(1)
}

// 根工程版本声明（#613 T02）：.nvmrc 与根 package.json engines 必须与 web 侧同源，
// 否则本地/CI 会用不同 Node 跑 Nx 与 npm ci。放在既有三处检查之后，保持既有报错顺序。
const repoRoot = resolve(root, '..')
const nvmrcPath = join(repoRoot, '.nvmrc')
const rootPackagePath = join(repoRoot, 'package.json')
const nodeVersionMismatches = []
if (!existsSync(nvmrcPath)) {
  nodeVersionMismatches.push('.nvmrc（缺失）')
} else if (readFileSync(nvmrcPath, 'utf8').trim() !== engineVersion) {
  nodeVersionMismatches.push(`.nvmrc → ${readFileSync(nvmrcPath, 'utf8').trim()}`)
}
if (!existsSync(rootPackagePath)) {
  nodeVersionMismatches.push('根 package.json（缺失）')
} else {
  const rootEngines = JSON.parse(readFileSync(rootPackagePath, 'utf8')).engines?.node
  if (rootEngines !== enginesNode) {
    nodeVersionMismatches.push(`根 package.json engines.node → ${rootEngines ?? '（缺失）'}`)
  }
}
if (nodeVersionMismatches.length > 0) {
  console.error(
    `Node 版本声明与 web/package.json engines.node (${enginesNode}) 不一致：\n${nodeVersionMismatches.join('\n')}`,
  )
  process.exit(1)
}

// JDK 主版本四方一致：server/pom.xml 的编译目标、各 workflow 的 java-version、
// 后端 Dockerfile 的构建阶段与运行阶段镜像。#327 把构建升到 JDK 27、运行升到已 EOL 的
// JDK 24，CI 却仍测 JDK 21——ci.yml 不构建镜像，三方错配可以完全绿着合并。
//
// 比对到主版本而不是完整版本：Maven 镜像 tag 与 temurin tag 的补丁号各自独立演进
// （3.9.9-eclipse-temurin-21 对 21-jre），钉死补丁号只会每轮误报。
const serverRoot = resolve(root, '..', 'server')
const pomJavaVersion = /<java\.version>\s*(\d+)\s*<\/java\.version>/.exec(
  readFileSync(join(serverRoot, 'pom.xml'), 'utf8'),
)
const pomCompilerRelease = /<maven\.compiler\.release>\s*(\d+)\s*<\/maven\.compiler\.release>/.exec(
  readFileSync(join(serverRoot, 'pom.xml'), 'utf8'),
)

if (!pomJavaVersion || !pomCompilerRelease) {
  console.error('server/pom.xml 缺少 <java.version> 或 <maven.compiler.release>，JDK 门禁无法比对')
  process.exit(1)
}

if (pomJavaVersion[1] !== pomCompilerRelease[1]) {
  console.error(
    `server/pom.xml 的 java.version (${pomJavaVersion[1]}) 与 maven.compiler.release (${pomCompilerRelease[1]}) 不一致`,
  )
  process.exit(1)
}

const jdkMajor = pomJavaVersion[1]

// java-version 同样可能写成裸值或带引号；setup-java 存在就必须钉版本（与 setup-node 同一纪律）。
const SETUP_JAVA = /uses:\s*actions\/setup-java@/
const WORKFLOW_JAVA_VERSION = /java-version:\s*['"]?(\d+)(?:\.\d+)*['"]?/g
const javaMismatches = []
const workflowsUsingSetupJava = []

for (const name of workflowFiles) {
  const text = readFileSync(join(workflowsDir, name), 'utf8')
  const declaresSetupJava = SETUP_JAVA.test(text)
  const versions = [...text.matchAll(WORKFLOW_JAVA_VERSION)].map((match) => match[1])

  if (declaresSetupJava && versions.length === 0) {
    javaMismatches.push({ file: name, version: '（缺失）' })
    continue
  }
  if (declaresSetupJava) workflowsUsingSetupJava.push(name)

  for (const version of versions) {
    if (version !== jdkMajor) javaMismatches.push({ file: name, version })
  }
}

if (workflowsUsingSetupJava.length === 0) {
  console.error(
    '没有任何 workflow 同时使用 actions/setup-java 与 java-version：要么已不用 setup-java，' +
      '要么改用了别的形态，请同步更新本检查',
  )
  process.exit(1)
}

if (javaMismatches.length > 0) {
  const detail = javaMismatches
    .map((ref) => `.github/workflows/${ref.file} → ${ref.version}`)
    .join('\n')
  console.error(`server/pom.xml 的 JDK ${jdkMajor} 与 workflow 的 java-version 不一致：\n${detail}`)
  process.exit(1)
}

// Dockerfile 两阶段都取 tag 里的 JDK 主版本：构建阶段是 maven:<ver>-eclipse-temurin-<jdk>，
// 运行阶段是 eclipse-temurin:<jdk>-jre。两处都必须存在——只钉构建会漏掉「运行在别的 JDK」。
const serverDockerfile = readFileSync(join(serverRoot, 'lingshu-oa-server', 'Dockerfile'), 'utf8')
const BUILD_JDK = /^FROM\s+(?:--platform=\S+\s+)?maven:\S*?eclipse-temurin-(\d+)/gm
const RUNTIME_JDK = /^FROM\s+(?:--platform=\S+\s+)?eclipse-temurin:(\d+)/gm
const buildJdks = [...serverDockerfile.matchAll(BUILD_JDK)].map((match) => match[1])
const runtimeJdks = [...serverDockerfile.matchAll(RUNTIME_JDK)].map((match) => match[1])

if (buildJdks.length === 0 || runtimeJdks.length === 0) {
  console.error(
    'server/lingshu-oa-server/Dockerfile 的构建阶段须为 FROM maven:<ver>-eclipse-temurin-<jdk>、' +
      '运行阶段须为 FROM eclipse-temurin:<jdk>-...：流水线形态已变，请同步更新本检查',
  )
  process.exit(1)
}

const dockerJavaMismatches = [
  ...buildJdks.map((version) => ({ stage: '构建', version })),
  ...runtimeJdks.map((version) => ({ stage: '运行', version })),
].filter((ref) => ref.version !== jdkMajor)

if (dockerJavaMismatches.length > 0) {
  const detail = dockerJavaMismatches
    .map((ref) => `server/lingshu-oa-server/Dockerfile 的${ref.stage}阶段 → JDK ${ref.version}`)
    .join('\n')
  console.error(`server/pom.xml 的 JDK ${jdkMajor} 与后端 Dockerfile 镜像不一致：\n${detail}`)
  process.exit(1)
}

// #430：发布的 manifest list 必须同时含 amd64 与 arm64。这条门禁守的是「补齐之后不回落」：
// 单平台时 arm64 宿主拉镜像直接报 no matching manifest，而发出这条 Release 的 CI 全绿，
// 缺陷只在用户机器上暴露。同时校验构建阶段钉了 $BUILDPLATFORM——不钉的话 arm64 目标会把
// Maven/npm 整个塞进 QEMU，publish 阶段的 timeout 撑不住。
//
// 报错一律带 file:line：自测注入用例的 expectPattern 按仓库约定要能指到注入点。
const PUBLISH_PLATFORMS = 'linux/amd64,linux/arm64'
const releasePath = join(workflowsDir, 'release.yml')
const releaseText = readFileSync(releasePath, 'utf8')

const lineOf = (text, index) => text.slice(0, index).split('\n').length
const at = (file, text, index) => `${file}:${lineOf(text, index)}`

// platforms: 的值；行内与 YAML 折行两种写法都认（本仓用行内）。
const declaredPlatforms = [...releaseText.matchAll(/^\s*platforms:\s*(.+)$/gm)].map((match) => ({
  value: match[1].trim(),
  location: at('.github/workflows/release.yml', releaseText, match.index),
}))
const IMAGE_BUILD_STEPS = 2

if (declaredPlatforms.length !== IMAGE_BUILD_STEPS) {
  console.error(
    `release.yml 应当有 ${IMAGE_BUILD_STEPS} 处 platforms:（后端与前端镜像各一处），` +
      `实际 ${declaredPlatforms.length} 处：发版流水线形态已变，请同步更新本检查（#430）`,
  )
  process.exit(1)
}

const wrongPlatforms = declaredPlatforms.filter((entry) => entry.value !== PUBLISH_PLATFORMS)
if (wrongPlatforms.length > 0) {
  console.error(
    `release.yml 的 platforms 必须逐字为 ${PUBLISH_PLATFORMS}（#430）：\n` +
      wrongPlatforms.map((entry) => `  - ${entry.location} 实际为 ${entry.value}`).join('\n'),
  )
  process.exit(1)
}

// 构建阶段钉 $BUILDPLATFORM 是两个 Dockerfile 各自的义务：只钉一个时，另一个平台仍然
// 整体落进 QEMU，而且从 release.yml 那头看不出来（platforms 是对的、CI 也是绿的，只是慢
// 到或撞超时）。这里按文件逐个断言，不依赖任何一处平台的写法。
//
// 方向也要判死：只断言「某处出现了 $BUILDPLATFORM」不够——把它钉到运行阶段会产出架构
// 标错的镜像（manifest 说 arm64、装的却是 amd64 的 eclipse-temurin/nginx，真跑必崩），
// 而门禁照样绿。所以要求首个 FROM（构建阶段）钉、其后 FROM（运行阶段）不钉。
const FROM_LINE = /^FROM\s+(--platform=\S+\s+)?/gm
const buildPlatformPinned = [
  { file: 'web/Dockerfile', text: readFileSync(dockerfilePath, 'utf8') },
  { file: 'server/lingshu-oa-server/Dockerfile', text: serverDockerfile },
].map((entry) => {
  const stages = [...entry.text.matchAll(FROM_LINE)].map((match) => ({
    platform: (match[1] ?? '').trim(),
    location: at(entry.file, entry.text, match.index),
  }))
  return {
    file: entry.file,
    // 没有 FROM 时 stages 为空，此时首个阶段视为未钉，归入违规；报错退回文件名。
    buildStage: stages[0] ?? { platform: '', location: entry.file },
    // 运行阶段只要出现 --platform= 就是错（不论值是什么），逐处收集以便点名。
    pinnedRuntimeStages: stages
      .slice(1)
      .filter((stage) => stage.platform.startsWith('--platform=')),
  }
})

const unpinned = buildPlatformPinned.filter(
  (entry) => entry.buildStage.platform !== '--platform=$BUILDPLATFORM',
)
const runtimePinned = buildPlatformPinned.filter((entry) => entry.pinnedRuntimeStages.length > 0)

if (unpinned.length > 0) {
  console.error(
    '多架构发布要求构建阶段（首个 FROM）钉 --platform=$BUILDPLATFORM（#430），' +
      '否则 Maven/npm 会在 QEMU 里跑：\n' +
      unpinned.map((entry) => `  - ${entry.buildStage.location} 的构建阶段没有钉`).join('\n'),
  )
  process.exit(1)
}

if (runtimePinned.length > 0) {
  console.error(
    '运行阶段不能钉 --platform=$BUILDPLATFORM（#430）：会产出架构标错的镜像（manifest 说是 ' +
      'arm64、装的却是 amd64 的基础镜像，实际起不来）：\n' +
      runtimePinned
        .flatMap((entry) => entry.pinnedRuntimeStages.map((stage) => `  - ${stage.location}`))
        .join('\n'),
  )
  process.exit(1)
}

// QEMU 是 arm64 目标在 amd64 runner 上能跑起来的唯一途径；漏装时 buildx 直接报
// "no match for platform in manifest"，错误信息指向基础镜像、离真正原因很远。
if (!/uses:\s*docker\/setup-qemu-action@/.test(releaseText)) {
  console.error(
    `缺少 docker/setup-qemu-action：多架构构建在 amd64 runner 上跑不了 arm64 阶段（#430）。` +
      `请加到 ${releasePath} 的 publish job，位置在 setup-buildx 之前`,
  )
  process.exit(1)
}

// ADR 0070：verify 与 verify:ci 只允许末位单测不同（本地不带覆盖率，CI 带），
// 前置步骤必须逐字相同；否则以后只往一条链加检查，CI 与提交前门禁就会漂移。
const verifyStatic = pkg.scripts?.['verify:static']
const verifySteps = (pkg.scripts?.verify ?? '').split('&&').map((step) => step.trim())
const verifyCiSteps = (pkg.scripts?.['verify:ci'] ?? '').split('&&').map((step) => step.trim())
const staticSteps = verifySteps.slice(0, -1)
const staticCiSteps = verifyCiSteps.slice(0, -1)

if (
  !verifyStatic ||
  staticSteps.length === 0 ||
  staticSteps.join('&&') !== staticCiSteps.join('&&') ||
  verifySteps.at(-1) !== 'npm run test:unit' ||
  verifyCiSteps.at(-1) !== 'npm run test:unit:coverage'
) {
  console.error(
    'verify 与 verify:ci 必须共享同一段 verify:static 前置步骤，末位分别为 test:unit / test:unit:coverage（ADR 0070）',
  )
  process.exit(1)
}

// #226：办事列表行选择器只允许出现在共享 helper 里。security-xss 曾复制一份没有
// #169 首轮正信号的裸扫，在慢 runner 上间歇红；禁止第三次复制。
const WORK_LIST_SELECTOR = '.work-list-item'
const WORK_LIST_HELPER = 'tests/helpers/work-list.ts'
const TEST_EXTENSIONS = new Set(['.ts', '.js', '.vue'])
const SKIP_DIRS = new Set(['node_modules', 'test-results', 'playwright-report'])

// #406：测试侧的「今天」必须按业务时区（Asia/Shanghai）算。CI runner 的进程时区是 UTC、
// 服务端 JVM 钉的是 +08:00（compose.yaml 的 TZ，与 ADR 0031 同源），进程本地时区推日期
// 会在业务日 00:00–08:00 两侧差一天，K12 就在该窗口必红；`toISOString().slice(0, 10)`
// 是 UTC 日期，同一窗口里是业务日的「昨天」。唯一 owner 是下面的模块，调用点只准引用它。
const BUSINESS_DATE_MODULE = 'tests/helpers/business-date.ts'
// monitor-data 的用例断言「固定 epoch 瞬间在本地墙钟上的展示串」，是显示契约而不是业务日
// 推算：它必须跟着进程时区才有意义，所以单点白名单，不是可复制的先例。
const BUSINESS_DATE_ALLOWLIST = new Set([
  BUSINESS_DATE_MODULE,
  'tests/unit/config/monitor-data.spec.js',
])

// #409：产品侧（`src/`）同一笔假设必须跟着服务端口径。浏览器本地时区推「今天」时，
// 业务日 00:00–08:00 两侧会与服务端 +08:00 分叉：人事「待入职」标签与统计卡数字相反、
// 报销预填发生日期直接 201、预约取消按钮与开始时间校验方向反了。唯一 owner 是
// `src/config/business-date.ts`；下面三处是**显示契约**（展示用户本机墙钟，不是业务日
// 推导），白名单在 docs/agents/testing.md 写明不是先例。
//
// 打卡页的秒级时钟曾在此白名单里，后来改成 `businessClock()`：打卡时刻以服务端为准，
// 钟面却按浏览器墙钟走，异地用户会看到「现在 10:00」而打卡记成 18:00。
const SRC_BUSINESS_DATE_MODULE = 'src/config/business-date.ts'
const SRC_BUSINESS_DATE_ALLOWLIST = new Set([
  SRC_BUSINESS_DATE_MODULE,
  // 工作台页头「11 月 3 日 周二」：用户看到的本机当天（注释已声明不做时区换算）。
  'src/work/workbench.ts',
  // 慢 SQL 时间戳：固定 epoch 瞬间在本机墙钟上的展示串。
  'src/config/monitor-data.ts',
  // 导出文件名里的时间戳：文件名标识本机下载时刻。
  'src/config/user-export.ts',
])
// 两个模式都按整段文本匹配而不是逐行：Prettier（printWidth 100）会把
// `someLongChain.toISOString()` 换行接 `.slice(0, 10)`，逐行扫会整类漏检。
// substring 与 slice 语义相同，一并拦；`toLocaleDateString({ timeZone })` 不拦——
// 它带显式时区时是合法写法，误报成本高于收益。
// 时刻分量（`getHours/getMinutes/getSeconds`）也必须拦：用浏览器墙钟拼
// `HH:mm` 与用本地日期拼「今天」是同一笔假设的两半（#409 的预约窗口就是这么错的）。
// `getDay`（派生星期）同理：投影到本地墙钟再取星期几是「按浏览器时区推日期」的变体；
// `getTimezoneOffset` 是更直接的本机偏移读取，一并拦（#414 评审指出这是已知盲区）。
const BUSINESS_DATE_PATTERNS = [
  /\b(?:getFullYear|getMonth|getDate|setDate|getDay|getHours|getMinutes|getSeconds|getTimezoneOffset)\s*\(/g,
  /toISOString\(\)\s*\.\s*(?:slice\(\s*0\s*,\s*10\s*\)|substring\(\s*0\s*,\s*10\s*\)|split\(\s*['"]T['"]\s*\)\s*\[\s*0\s*\])/g,
]

const violations = []
// 同一行可能同时命中两个模式，按 file:line 去重后只报一次。
const businessDateViolations = new Map()

/** 遍历目录下所有被测代码文件（`tests/**` 与 `src/**` 共用）。 */
function eachSourceFile(dir, onFile) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name)
    if (entry.isDirectory()) {
      if (!SKIP_DIRS.has(entry.name)) eachSourceFile(path, onFile)
      continue
    }
    if (!TEST_EXTENSIONS.has(extname(entry.name))) continue
    const relPath = relative(root, path).split('\\').join('/')
    onFile({ path, relPath })
  }
}

function scanWorkListSelector(dir) {
  eachSourceFile(dir, ({ path, relPath }) => {
    if (relPath === WORK_LIST_HELPER) return
    readFileSync(path, 'utf8')
      .split('\n')
      .forEach((line, index) => {
        if (line.includes(WORK_LIST_SELECTOR)) {
          violations.push(`${relPath}:${index + 1}: ${line.trim()}`)
        }
      })
  })
}

function scanBusinessDates(dir, allowlist) {
  eachSourceFile(dir, ({ path, relPath }) => {
    if (allowlist.has(relPath)) return
    const text = readFileSync(path, 'utf8')
    const lines = text.split('\n')
    for (const pattern of BUSINESS_DATE_PATTERNS) {
      pattern.lastIndex = 0
      for (const match of text.matchAll(pattern)) {
        // 行号取匹配起点：不折行时就是那一行本身，折行时落在链中间（`.toISOString()`），
        // 同样能定位到出处。
        const lineNumber = text.slice(0, match.index).split('\n').length
        const location = `${relPath}:${lineNumber}`
        if (!businessDateViolations.has(location)) {
          businessDateViolations.set(location, `${location}: ${lines[lineNumber - 1].trim()}`)
        }
      }
    }
  })
}

scanWorkListSelector(join(root, 'tests'))
scanBusinessDates(join(root, 'tests'), BUSINESS_DATE_ALLOWLIST)
scanBusinessDates(join(root, 'src'), SRC_BUSINESS_DATE_ALLOWLIST)

if (violations.length > 0) {
  console.error(
    `办事列表行选择器 ${WORK_LIST_SELECTOR} 只能出现在 ${WORK_LIST_HELPER}（#226），以下位置请改用共享 helper：\n${violations.join('\n')}`,
  )
  process.exit(1)
}

if (businessDateViolations.size > 0) {
  console.error(
    `业务日期只能用 ${BUSINESS_DATE_MODULE}（测试侧，#406）或 ${SRC_BUSINESS_DATE_MODULE}（产品侧，#409）的 ` +
      `businessToday / businessMonth / businessNowLocal / businessClock：` +
      `浏览器/runner 本地时区与服务端 +08:00 在业务日 00:00–08:00 会差一天。` +
      `以下位置请改为引用对应模块：\n${[...businessDateViolations.values()].join('\n')}`,
  )
  process.exit(1)
}

// #431 复审抓到的形态：`run:` 块里把 `${revision}` 写成了 `$` 紧邻 `{{` 的形态（双花括号），
// 那会被 workflow 解析器当作表达式起始，`revision` 不是合法 named-value，
// 该 step 在脚本启动前就失败——静态门禁、prettier、CI 全绿，只有打 tag 时才炸。
//
// 这里只挑最有杀伤力的一种：`$` 紧邻 `{{`，且 `{{` 后第一个标识符不是 GitHub 上下文。
// 不做完整的表达式语法检查（那是 actionlint 的活，本地按需
// `actionlint .github/workflows/*.yml` 人工跑，CI 不依赖它），因为误报会把门禁变成噪声：
// 这条只保证自测能独立复现该类缺陷。
const ALLOWED_EXPRESSION_HEADS = new Set([
  'github',
  'env',
  'vars',
  'secrets',
  'steps',
  'needs',
  'matrix',
  'job',
  'runner',
  'inputs',
  'strategy',
])

const undefinedExpressions = []

for (const name of workflowFiles) {
  const text = readFileSync(join(workflowsDir, name), 'utf8')
  for (const match of text.matchAll(/\$\{\{\s*([A-Za-z_][A-Za-z0-9_]*)/g)) {
    const head = match[1]
    if (ALLOWED_EXPRESSION_HEADS.has(head)) continue
    const line = text.slice(0, match.index).split('\n').length
    // `'$' + '{{'` 拼接而不是写成字面量：本文件里出现 `$` + `{{` 会被这个门禁自己当成违规样例
    // （与 #431 那条缺陷同构），也会让报错文案里的插值提前求值。
    undefinedExpressions.push(
      `.github/workflows/${name}:${line} 表达式 ${'$'}{{ ${head} … }} 的首个标识符不是 GitHub 上下文` +
        `（合法：${[...ALLOWED_EXPRESSION_HEADS].join(', ')}）`,
    )
  }
}

if (undefinedExpressions.length > 0) {
  console.error(
    'workflow 引用了未定义的表达式命名值（#431 复审：这类写法 CI 全绿、打 tag 时才炸）：\n' +
      undefinedExpressions.join('\n'),
  )
  process.exit(1)
}

// #461 retro：并发/阻塞断言用固定毫秒等待（`Thread.sleep(150)`、
// `await(300, TimeUnit.MILLISECONDS)`）在慢机器上会假绿，证明不了「确实被阻塞」。
// 白名单是既有技术债，只减不增：修掉一处就删一条，未命中同样报错提醒清理。
const FIXED_WAIT_PATTERNS = [
  { label: 'Thread.sleep', pattern: /Thread\.sleep\s*\(\s*[\d_]+\s*\)/g },
  {
    label: 'await 毫秒级 TimeUnit',
    pattern:
      /\.await\s*\(\s*[\d_]+\s*,\s*TimeUnit\.(?:MILLISECONDS|MICROSECONDS|NANOSECONDS)\s*\)/g,
  },
]

const FIXED_WAIT_ALLOWLIST = new Set([])

const javaTestFiles = []

function collectJavaTests(dir) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name)
    if (entry.isDirectory()) {
      if (entry.name !== 'target' && entry.name !== 'node_modules') collectJavaTests(path)
      continue
    }
    if (!entry.isFile() || extname(entry.name) !== '.java') continue
    const relPath = relative(serverRoot, path).split('\\').join('/')
    if (relPath.includes('/src/test/')) javaTestFiles.push({ path, relPath: `server/${relPath}` })
  }
}

collectJavaTests(serverRoot)

const fixedWaitViolations = []
const matchedFixedWaits = new Set()

for (const { path, relPath } of javaTestFiles) {
  const text = readFileSync(path, 'utf8')
  for (const { label, pattern } of FIXED_WAIT_PATTERNS) {
    for (const match of text.matchAll(pattern)) {
      const key = `${relPath}::${match[0].replace(/\s+/g, '')}`
      matchedFixedWaits.add(key)
      if (FIXED_WAIT_ALLOWLIST.has(key)) continue
      const line = text.slice(0, match.index).split('\n').length
      fixedWaitViolations.push(`${relPath}:${line} ${label} ${match[0].trim()}`)
    }
  }
}

const staleFixedWaits = [...FIXED_WAIT_ALLOWLIST].filter((key) => !matchedFixedWaits.has(key))

if (fixedWaitViolations.length > 0 || staleFixedWaits.length > 0) {
  console.error(
    '并发测试不能用固定毫秒等待证明阻塞（#461 retro）：用屏障或锁超时；白名单只减不增。',
  )
  if (fixedWaitViolations.length > 0) {
    console.error(`新增固定等待：\n${fixedWaitViolations.map((item) => `  - ${item}`).join('\n')}`)
  }
  if (staleFixedWaits.length > 0) {
    console.error(
      `白名单条目已不再命中，请从 FIXED_WAIT_ALLOWLIST 删除：\n` +
        staleFixedWaits.map((item) => `  - ${item}`).join('\n'),
    )
  }
  process.exit(1)
}

// #544：服务端测试里用 `LocalDateTime.now()` / `LocalTime.now()` 构造时间会跟随进程时区。
// CI runner 是 UTC、生产是 +08:00，两边凌晨窗口不同：`now().minusHours(2)` 在 PST 凌晨
// 会落到前一天，先命中「同一自然日」校验导致断言失配，而 CI 恒绿。测试里的「过去/未来」
// 写成同日固定时刻（`LocalDate.now().minusDays(1).atTime(12, 0)`）；会话登录时刻是唯一
// 合理的墙钟 now() 用法，逐文件白名单。
const LOCAL_NOW_PATTERNS = [
  { label: 'LocalDateTime.now()', pattern: /\bLocalDateTime\.now\s*\(\s*\)/g },
  { label: 'LocalTime.now()', pattern: /\bLocalTime\.now\s*\(\s*\)/g },
]

const LOCAL_NOW_ALLOWLIST = new Set([
  'server/lingshu-oa-server/src/test/java/com/lautung/lingshu/oa/support/TestAuthTokens.java::LocalDateTime.now()',
])

const localNowViolations = []
const matchedLocalNows = new Set()

for (const { path, relPath } of javaTestFiles) {
  const text = readFileSync(path, 'utf8')
  for (const { label, pattern } of LOCAL_NOW_PATTERNS) {
    for (const match of text.matchAll(pattern)) {
      const key = `${relPath}::${match[0].replace(/\s+/g, '')}`
      matchedLocalNows.add(key)
      if (LOCAL_NOW_ALLOWLIST.has(key)) continue
      const line = text.slice(0, match.index).split('\n').length
      localNowViolations.push(`${relPath}:${line} ${label}`)
    }
  }
}

const staleLocalNows = [...LOCAL_NOW_ALLOWLIST].filter((key) => !matchedLocalNows.has(key))

if (localNowViolations.length > 0 || staleLocalNows.length > 0) {
  console.error(
    '服务端测试不能用 LocalDateTime.now() / LocalTime.now() 构造时间（#544）：它们跟随进程时区，' +
      'CI（UTC）绿而本机（如 PST 凌晨）会先命中跨日校验；改用 LocalDate.now().minusDays(1).atTime(12, 0) 这类同日固定时刻。',
  )
  if (localNowViolations.length > 0) {
    console.error(
      `新增进程时区依赖：\n${localNowViolations.map((item) => `  - ${item}`).join('\n')}`,
    )
  }
  if (staleLocalNows.length > 0) {
    console.error(
      `白名单条目已不再命中，请从 LOCAL_NOW_ALLOWLIST 删除：\n` +
        staleLocalNows.map((item) => `  - ${item}`).join('\n'),
    )
  }
  process.exit(1)
}

console.log(
  `test tooling ok (vitest ${vitest}, @playwright/test ${playwrightPkg}, ` +
    `playwright 容器 ${containerReferences.length} 处引用一致, ` +
    `node ${engineVersion} 与 workflow / Dockerfile 一致, ` +
    `jdk ${jdkMajor} 与 workflow / Dockerfile 两阶段一致, ` +
    `发布平台 ${declaredPlatforms.length} 处为 ${PUBLISH_PLATFORMS} 且构建阶段钉 BUILDPLATFORM, ` +
    `并发固定等待白名单 ${FIXED_WAIT_ALLOWLIST.size} 处, ` +
    `进程时区白名单 ${LOCAL_NOW_ALLOWLIST.size} 处)`,
)
