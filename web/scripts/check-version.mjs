import { readFileSync, readdirSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

// #431：版本口径只有一个（ADR 0085）。发布 tag、web/package.json、后端父 POM 的 <revision>
// 三者逐字相等；模块 POM 一律引用 ${revision}，不再出现字面版本。
//
// 为什么要有静态门禁：后端版本曾长期停在 1.0-SNAPSHOT 而 release.yml 只比较主三元组
// （"1.0.0" 与 "1.0-SNAPSHOT" 的前三段都是 1.0.0），于是「比了但永远不触发」，发出去的
// 镜像内部 pom.properties 自称 SNAPSHOT。这类漂移在 CI 里没有任何红点，只能靠断言。
const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..')
const serverRoot = join(root, 'server')
const PROJECT_GROUP = 'com.lautung.lingshu'

const errors = []
const lineOf = (text, index) => text.slice(0, index).split('\n').length

const project = JSON.parse(readFileSync(join(root, 'web/package.json'), 'utf8'))
const webVersion = String(project.version ?? '')
if (!/^\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?$/.test(webVersion)) {
  errors.push(`web/package.json 的 version 不是合法语义化版本：${webVersion}`)
}

// lockfile 的两处 version 也要一起抬：`npm ci` 在两者不一致时直接失败，而失败信息
// 指向 lockfile 与 package.json 的差异，看起来像「忘了提交 lock」。
const lockPath = join(root, 'web/package-lock.json')
const lock = JSON.parse(readFileSync(lockPath, 'utf8'))
for (const [label, value] of [
  ['package-lock.json 的 version', lock.version],
  ['package-lock.json 的 packages[""].version', lock.packages?.['']?.version],
]) {
  if (value !== webVersion) {
    errors.push(`${label} (${value}) 与 web/package.json 的 version (${webVersion}) 不一致`)
  }
}

const serverFiles = [
  join(serverRoot, 'pom.xml'),
  ...readdirSync(serverRoot, { withFileTypes: true })
    .filter((entry) => entry.isDirectory() && entry.name.startsWith('lingshu-oa-'))
    .map((entry) => join(serverRoot, entry.name, 'pom.xml')),
]

/** 把一段 XML 拆成 `<tag>…</tag>` 块，块内 <version> 的绝对位置也要能拿到（报错定位到版本行）。 */
function blocks(text, tag) {
  const pattern = new RegExp(`<${tag}>([\\s\\S]*?)</${tag}>`, 'g')
  return [...text.matchAll(pattern)].map((match) => {
    const body = match[1]
    const bodyStart = match.index + tag.length + 2
    const version = /<version>([^<]*)<\/version>/.exec(body)
    return {
      body,
      index: match.index,
      versionIndex: version ? bodyStart + version.index : match.index,
      version: version?.[1],
    }
  })
}

for (const file of serverFiles) {
  const relativePath = file.slice(root.length + 1)
  const text = readFileSync(file, 'utf8')

  // 本项目坐标只允许两种引用：<parent> 与兄弟 <dependency> 都写 ${revision}
  // （coverage-report 的聚合依赖继续用 ${project.version}，等价且更贴合语义）。
  for (const block of [...blocks(text, 'parent'), ...blocks(text, 'dependency')]) {
    const isOwnGroup = block.body.includes(`<groupId>${PROJECT_GROUP}</groupId>`)
    if (!isOwnGroup) continue
    const location = `${relativePath}:${lineOf(text, block.versionIndex)}`
    if (block.version == null) {
      errors.push(`${location} 本项目坐标缺少 <version>（应为 \${revision}）`)
      continue
    }
    const value = block.version.trim()
    if (value !== '${revision}' && value !== '${project.version}') {
      errors.push(
        `${location} 本项目坐标写死了版本 ${value}：` +
          '改用 ${revision}，抬版本只改父 POM 的 <revision>（ADR 0085）',
      )
    }
  }

  // 兜底：任何模块 POM 都不该再出现 SNAPSHOT 字面量。写死具体版本号会被上面的坐标断言拦住，
  // 但 SNAPSHOT 是「内部元数据自称会变」的那类污染，单独再断一次（不写死 1.0 前缀，
  // 换成 2.0-SNAPSHOT 一样要红）。
  const snapshot = /[\w.-]*\d-SNAPSHOT/.exec(text)
  if (snapshot) {
    errors.push(
      `${relativePath}:${lineOf(text, snapshot.index)} 残留 SNAPSHOT 字面版本 ${snapshot[0]}`,
    )
  }
}

const parentPath = join(serverRoot, 'pom.xml')
const parentText = readFileSync(parentPath, 'utf8')

// 父 POM 自身的 <version>：跳过 <parent> 块后的第一个 <version>。
const afterParent = parentText.slice(parentText.indexOf('</parent>'))
const ownVersion = /<version>([^<]*)<\/version>/.exec(afterParent)
if (!ownVersion) {
  errors.push('server/pom.xml 缺少父 POM 自身的 <version>')
} else if (ownVersion[1].trim() !== '${revision}') {
  const index = parentText.indexOf('</parent>') + ownVersion.index
  errors.push(
    `server/pom.xml:${lineOf(parentText, index)} 父 POM 自身的 <version> 应为 \${revision}，` +
      `实际为 ${ownVersion[1].trim()}`,
  )
}

const revisionMatch = /<revision>([^<]*)<\/revision>/.exec(parentText)
if (!revisionMatch) {
  errors.push('server/pom.xml 的 <properties> 缺少 <revision>：后端版本真值应只在这里声明一次')
} else if (revisionMatch[1].trim() !== webVersion) {
  errors.push(
    `server/pom.xml:${lineOf(parentText, revisionMatch.index)} <revision> (${revisionMatch[1].trim()}) ` +
      `与 web/package.json 的 version (${webVersion}) 不一致：两者必须在同一次抬版本里一起改`,
  )
}

// release.yml 的版本检查必须是硬门禁。断言它的形态：读 <revision> 后严格相等；
// 不允许回到「比较主三元组 + ::warning::」——那等于没有门禁（#431 的实际状态）。
const releasePath = join(root, '.github/workflows/release.yml')
const releaseText = readFileSync(releasePath, 'utf8')

if (!releaseText.includes('m:properties/m:revision')) {
  errors.push(
    '.github/workflows/release.yml 的版本检查没有读 server/pom.xml 的 <revision>：后端版本不再被校验',
  )
}

for (const [forbidden, reason] of [
  ['::warning::', '只警告不拦门禁（#431 的原形态，等于没有门禁）'],
  ['split("-", 1)[0]', '按主三元组比较，预发布与补丁号漂移会被漏过'],
]) {
  const index = releaseText.indexOf(forbidden)
  if (index >= 0) {
    errors.push(
      `.github/workflows/release.yml:${lineOf(releaseText, index)} 版本检查出现 ${forbidden}：${reason}`,
    )
  }
}

if (errors.length > 0) {
  console.error('版本口径检查失败：')
  for (const error of errors) console.error(`  - ${error}`)
  process.exit(1)
}

console.log(
  `version ok (web/package.json 与 server/pom.xml <revision> 同为 ${webVersion}, ` +
    `${serverFiles.length - 1} 个模块 POM 全部引用 \${revision}, release.yml 严格相等)`,
)
