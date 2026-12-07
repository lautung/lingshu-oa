import { execFileSync } from 'node:child_process'
import { lstatSync, readFileSync, readlinkSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')

// 零容忍：全仓受控文本文件都过这道门，没有历史文档白名单，也没有 @author 行豁免。
// 旧品牌、课程、面试作品与二开改造词汇一律不得回流。
//
// 仓库已重命名为 lautung/lingshu-oa（#318）：迁移期那条「只放行旧仓库完整 URL 前缀」
// 的临时白名单随之删除。现在旧仓库地址本身也算违规，全仓零例外。

// 不再按扩展名/文件名白名单收集：零容忍门禁必须覆盖所有受控文件，否则
// Makefile、.env.example 这类无扩展名或无白名单名的文件会漏扫。
// 二进制探测：前 8000 字节内出现 NUL 字节即视为二进制并跳过。
const BINARY_PROBE_BYTES = 8000

// 每条 pattern 只写唯一的那段字符，末尾统一加 /i：旧品牌词出现过 GuiguException /
// GUIGU_OA_ / GUIGU-OA 等多种大小写形态，逐条枚举永远漏一种。
const LEGACY_TERMS = [
  { label: 'com.atguigu 包名', pattern: /com\.atguigu|com\/atguigu/ },
  // 裸 atguigu 单独一条：删掉 @author 豁免后，`@author atguigu` 这类注释既不匹配
  // com.atguigu 也不含 guigu-oa，曾经整条绕过门禁（复审实测）。
  { label: 'atguigu 课程组织名', pattern: /atguigu/ },
  { label: 'GuiguException', pattern: /GuiguException/ },
  { label: 'ServiceAuthApplication', pattern: /ServiceAuthApplication/ },
  { label: 'guigu.oa. 配置前缀', pattern: /guigu\.oa\./ },
  { label: 'GUIGU_OA_ 环境变量前缀', pattern: /guigu_oa_/ },
  { label: 'guigu.jwt. 配置前缀', pattern: /guigu\.jwt\./ },
  { label: 'guigu-oa-parent 坐标', pattern: /guigu-oa-parent/ },
  {
    label: 'service-oa 服务名',
    pattern: /(?<![A-Za-z0-9_-])service-oa(?![A-Za-z0-9_-])/,
  },
  { label: 'guigu-oa / guigu_oa 旧仓库名', pattern: /guigu[-_]oa/ },
  { label: '尚硅谷', pattern: /尚硅谷/ },
  { label: '谷粒', pattern: /谷粒/ },
  { label: '云尚', pattern: /云尚/ },
  { label: '面试作品', pattern: /面试作品/ },
  { label: '二开', pattern: /二开/ },
].map((term) => ({ ...term, pattern: new RegExp(term.pattern.source, 'i') }))

const files = execFileSync('git', ['ls-files', '--full-name', '-z'], {
  cwd: root,
  encoding: 'utf8',
})
  .split('\0')
  .filter(Boolean)

const errors = []
let scannedFiles = 0
let skippedBinary = 0

for (const file of files) {
  // 检查器自身含旧词模式字面量，不参与扫描。
  if (file === 'scripts/check-legacy-terms.mjs') continue
  const absPath = resolve(root, file)
  const stats = lstatSync(absPath)

  if (stats.isSymbolicLink()) {
    // 符号链接扫描的是**链接目标字符串本身**，不是它指向的内容：目标路径同样会
    // 泄漏旧仓库名或本机绝对路径，而 statSync 跟随链接后 isFile() 对目录链接返回
    // false，#319 的 web/node_modules 就是靠这个盲区把
    // `/Users/.../guigu-oa/web/node_modules` 提交进仓库的。
    // 悬空链接也不能崩：读链接本身不要求目标存在。
    scannedFiles += 1
    const target = readlinkSync(absPath)
    for (const term of LEGACY_TERMS) {
      if (term.pattern.test(target)) {
        errors.push(`${file} 符号链接目标含旧品牌词 ${term.label}：${target.slice(0, 120)}`)
      }
    }
    continue
  }

  if (!stats.isFile()) continue
  const buf = readFileSync(absPath)
  if (buf.subarray(0, BINARY_PROBE_BYTES).includes(0)) {
    skippedBinary += 1
    continue
  }

  scannedFiles += 1
  const text = buf.toString('utf8')
  text.split('\n').forEach((line, index) => {
    for (const term of LEGACY_TERMS) {
      if (!term.pattern.test(line)) continue
      // `file` 本身已是相对仓库根的路径（git ls-files 的输出）；再套 relative(root, file)
      // 会在 cwd 不是仓库根时（如从 web/ 跑 npm run check:legacy）拼出错路径。
      errors.push(`${file}:${index + 1} 旧品牌词 ${term.label}：${line.trim().slice(0, 120)}`)
    }
  })
}

if (errors.length) {
  console.error(
    `旧品牌词检查失败（零容忍，已扫 ${scannedFiles} 个受控文件，跳过 ${skippedBinary} 个二进制文件）：`,
  )
  for (const error of errors) console.error(`  - ${error}`)
  process.exit(1)
}

console.log(
  `legacy terms ok (${scannedFiles} tracked files scanned, ${skippedBinary} binary skipped, no allowlist)`,
)
