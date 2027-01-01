import { readFileSync, readdirSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

/**
 * 契约测试的负例要能指认是哪个分支拒绝的（bb2ee5a 的约定，ADR 0034）。
 *
 * 三条机械规则：
 * 1. 非 200 的响应码断言必须同链能指认拒绝分支：201 的 HTTP 恒 200 且有校验/业务/兜底多种拒绝理由，必须钉 `$.message`；其余非 200 响应码（205/208/209/210 等，205 文案由两个 producer 统一为「没有操作权限」）须钉 `$.message` 或显式 HTTP `status()` 断言。只钉 code 时分支一换会以别的理由继续绿。
 * 2. 控制器的 `@RequestBody` 不得是 MyBatis 实体（配置写请求体必须是 `vo/*Request`），含 `@RequestBody(required = false)` / 参数注解等写法。
 * 3. `*SaveRequest` 不得声明 `id`——save 只创建（按类体字段扫描，不依赖单行 `private ... id;` 正则）。
 */

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const serverJava = join(root, 'server')
const errors = []

function walk(dir, filter, out = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name)
    if (entry.isDirectory()) {
      if (entry.name === 'target' || entry.name === 'node_modules') continue
      walk(path, filter, out)
    } else if (filter(path)) {
      out.push(path)
    }
  }
  return out
}

/** 按顶层 `;` 切 Java 语句，跳过字符串、字符、注释。只按圆/方括号计深：花括号是方法体，不该拦住语句结束。 */
function statements(source) {
  const out = []
  let start = 0
  let depth = 0
  let inString = false
  let inChar = false
  let lineComment = false
  let blockComment = false
  for (let i = 0; i < source.length; i += 1) {
    const char = source[i]
    const next = source[i + 1]
    if (lineComment) {
      if (char === '\n') lineComment = false
      continue
    }
    if (blockComment) {
      if (char === '*' && next === '/') {
        blockComment = false
        i += 1
      }
      continue
    }
    if (inString) {
      if (char === '\\') i += 1
      else if (char === '"') inString = false
      continue
    }
    if (inChar) {
      if (char === '\\') i += 1
      else if (char === "'") inChar = false
      continue
    }
    if (char === '/' && next === '/') {
      lineComment = true
      i += 1
      continue
    }
    if (char === '/' && next === '*') {
      blockComment = true
      i += 1
      continue
    }
    if (char === '"') {
      inString = true
      continue
    }
    if (char === "'") {
      inChar = true
      continue
    }
    if (char === '(' || char === '[') depth += 1
    else if (char === ')' || char === ']') depth -= 1
    else if (char === ';' && depth === 0) {
      out.push({ start, text: source.slice(start, i + 1) })
      start = i + 1
    }
  }
  return out
}

function lineOf(lineStarts, offset) {
  let low = 0
  let high = lineStarts.length - 1
  while (low < high) {
    const mid = Math.ceil((low + high) / 2)
    if (lineStarts[mid] <= offset) low = mid
    else high = mid - 1
  }
  return low + 1
}

function lineStartsOf(source) {
  const starts = [0]
  for (let i = 0; i < source.length; i += 1) if (source[i] === '\n') starts.push(i + 1)
  return starts
}

const CODE_ASSERTION = /jsonPath\(\s*["']\$\.code["']\s*\)\.value\(\s*(\d+)\s*\)/g
const MESSAGE_ASSERTION = /jsonPath\(\s*["']\$\.message["']\s*\)/
const STATUS_ASSERTION = /status\(\)\.is\w+\(\)|status\(\)\.is\(\s*\d+\s*\)/

// 规则 1：非 200 响应码断言必须能指认拒绝分支（201 必须钉 message；其余需 message 或 HTTP status）。
for (const path of walk(serverJava, (p) => p.endsWith('.java') && p.includes('/src/test/java/'))) {
  const source = readFileSync(path, 'utf8')
  if (!source.includes('$.code')) continue
  const lineStarts = lineStartsOf(source)
  for (const statement of statements(source)) {
    const hasMessage = MESSAGE_ASSERTION.test(statement.text)
    const hasStatus = STATUS_ASSERTION.test(statement.text)
    for (const match of statement.text.matchAll(CODE_ASSERTION)) {
      const code = match[1]
      if (code === '200') continue
      const offset = statement.start + match.index
      if (code === '201' && !hasMessage) {
        errors.push(
          `${relative(root, path)}:${lineOf(lineStarts, offset)} 断言 code=${code} 但没钉 message：分支一换会以别的理由继续绿`,
        )
        continue
      }
      if (code !== '201' && !hasMessage && !hasStatus) {
        errors.push(
          `${relative(root, path)}:${lineOf(lineStarts, offset)} 断言 code=${code} 但没钉 message 或 HTTP status：无法指认拒绝分支`,
        )
      }
    }
  }
}

// 规则 2：控制器不得把 MyBatis 实体当请求体。
const entityNames = new Set()
for (const path of walk(join(serverJava, 'lingshu-oa-model/src/main/java'), (p) =>
  p.endsWith('.java'),
)) {
  const source = readFileSync(path, 'utf8')
  if (!source.includes('@TableName(')) continue
  const declaration = source.match(/public class (\w+)/)
  if (declaration) entityNames.add(declaration[1])
}

// @RequestBody 可能带 (required = false) 与参数注解（@Valid 等），类型也可能含泛型内注解。
const REQUEST_BODY_PARAM =
  /@RequestBody(?:\s*\([^)]*\))?\s+(?:(?:@[\w.]+(?:\([^)]*\))?\s+)*)([\w$.<>?,[\]@\s]+?)\s+(\w+)\s*[,)]/g
for (const path of walk(serverJava, (p) => p.endsWith('.java') && p.includes('/src/main/java/'))) {
  const source = readFileSync(path, 'utf8')
  if (!source.includes('@RequestBody')) continue
  const lineStarts = lineStartsOf(source)
  for (const match of source.matchAll(REQUEST_BODY_PARAM)) {
    const type = match[1]
      .replace(/@[\w.]+(?:\([^)]*\))?/g, ' ')
      .replace(/\bfinal\b/g, ' ')
      .replace(/\s+/g, '')
    const simple = type.split('.').pop().replace(/<.*$/, '')
    if (!entityNames.has(simple)) continue
    errors.push(
      `${relative(root, path)}:${lineOf(lineStarts, match.index)} @RequestBody 用了实体 ${type}：配置写请求体收在 vo/*Request（ADR 0034）`,
    )
  }
}

/**
 * 类体深度 1 的字段声明（跳过方法体/字符串/注释），返回 `id` 字段在源码中的偏移。
 * 不依赖 `private ... id;` 单行正则：可见性、final/初始值、换行都不再漏检。
 */
function saveRequestIdOffsets(source) {
  const offsets = []
  let depth = 0
  let segmentStart = 0
  let inString = false
  let inChar = false
  let lineComment = false
  let blockComment = false
  for (let i = 0; i < source.length; i += 1) {
    const char = source[i]
    const next = source[i + 1]
    if (lineComment) {
      if (char === '\n') lineComment = false
      continue
    }
    if (blockComment) {
      if (char === '*' && next === '/') {
        blockComment = false
        i += 1
      }
      continue
    }
    if (inString) {
      if (char === '\\') i += 1
      else if (char === '"') inString = false
      continue
    }
    if (inChar) {
      if (char === '\\') i += 1
      else if (char === "'") inChar = false
      continue
    }
    if (char === '/' && next === '/') {
      lineComment = true
      i += 1
      continue
    }
    if (char === '/' && next === '*') {
      blockComment = true
      i += 1
      continue
    }
    if (char === '"') {
      inString = true
      continue
    }
    if (char === "'") {
      inChar = true
      continue
    }
    if (char === '{') {
      depth += 1
      if (depth === 1) segmentStart = i + 1
      continue
    }
    if (char === '}') {
      depth = Math.max(0, depth - 1)
      if (depth <= 1) segmentStart = i + 1
      continue
    }
    if (char !== ';' || depth !== 1) continue
    const segment = source.slice(segmentStart, i)
    const cleaned = segment.replace(/@[\w.]+(?:\([^)]*\))?/g, ' ').trim()
    if (cleaned && !cleaned.includes('(') && !cleaned.includes(')')) {
      const field =
        /^(?:(?:private|protected|public)\s+)?(?:(?:final|static|transient|volatile)\s+)*[\w$.<>?,[\]\s]+?\s+id(?:\s*=[\s\S]*)?$/.exec(
          cleaned,
        )
      if (field) {
        const idIndex = segment.search(/\bid\b(?=\s*(?:=|$))/)
        offsets.push(segmentStart + Math.max(0, idIndex))
      }
    }
    segmentStart = i + 1
  }
  return offsets
}

// 规则 3：Save 请求体不含 id。
for (const path of walk(
  serverJava,
  (p) => p.endsWith('SaveRequest.java') && p.includes('/src/main/java/'),
)) {
  const source = readFileSync(path, 'utf8')
  const lineStarts = lineStartsOf(source)
  for (const offset of saveRequestIdOffsets(source)) {
    errors.push(
      `${relative(root, path)}:${lineOf(lineStarts, offset)} Save 请求体声明了 id：save 只创建，update 才带主键（ADR 0034）`,
    )
  }
}

// 规则 4：MyBatis XML 禁止使用 PostgreSQL 不接受、但 H2/MySQL 放行的写法（#639/#646）：
//   - 反引号标识符：H2/MySQL 接受，PostgreSQL 语法报错；
//   - IFNULL(...)：H2/MySQL 函数，PostgreSQL 没有（改用 COALESCE）；
//   - ESCAPE '\\'（双反斜杠转义串）：PostgreSQL standard_conforming_strings=on 下 escape 串必须是
//     单字符，报 invalid escape string（单反斜杠 ESCAPE '\' 在 PostgreSQL 合法）。
const PG_IDIOM_CHECKS = [
  {
    pattern: /`/g,
    message:
      'MyBatis XML 禁止使用反引号标识符：H2/MySQL 接受但 PostgreSQL 语法报错，请改用标准标识符',
  },
  {
    pattern: /\bIFNULL\s*\(/gi,
    message:
      'MyBatis XML 禁止使用 IFNULL()：H2/MySQL 接受但 PostgreSQL 无此函数，请改用 COALESCE()',
  },
  {
    pattern: /\bESCAPE\s*'\\\\'/gi,
    message:
      "MyBatis XML 禁止使用 ESCAPE 双反斜杠转义串：PostgreSQL 下转义串必须是单字符，请改用 ESCAPE '!' 等单字符转义符",
  },
]
for (const path of walk(serverJava, (p) => p.endsWith('.xml') && p.includes('/mapper/xml/'))) {
  const source = readFileSync(path, 'utf8')
  const stripped = source.replace(/<!--[\s\S]*?-->/g, (comment) => comment.replace(/[^\n]/g, ' '))
  const lineStarts = lineStartsOf(stripped)
  for (const { pattern, message } of PG_IDIOM_CHECKS) {
    for (const match of stripped.matchAll(pattern)) {
      errors.push(`${relative(root, path)}:${lineOf(lineStarts, match.index)} ${message}`)
    }
  }
}

const checked = walk(serverJava, (p) => p.endsWith('.java') && p.includes('/src/test/java/')).length
if (errors.length) {
  console.error('契约检查失败：')
  for (const error of errors) console.error(`  - ${error}`)
  process.exit(1)
}
console.log(`contracts ok (${checked} server tests, ${entityNames.size} entities)`)
