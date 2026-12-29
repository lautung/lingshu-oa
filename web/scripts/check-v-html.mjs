#!/usr/bin/env node
import { spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, relative, resolve, sep } from 'node:path'
import { fileURLToPath } from 'node:url'

/**
 * 守卫 ADR 0028/0055/0081：全仓只有一个 v-html 渲染面（公共富文本组件）。
 * ESLint 已对该文件关闭 `vue/no-v-html`；这里防止例外静默扩散到第二个文件。
 *
 * 只扫 `.vue` 模板（v-html 是模板指令），注释里提到它不算注入。
 * 扫描前剥离 HTML 注释，并用小词法分析 `<script>` 内的 JS/TS 注释、字符串、模板字符串与
 * 正则字面量（#538/#527）：正则里的 `\/` 与字符串里的 `//` 都不会被误当注释，正则/注释/
 * 字面量里的 v-html 也不会误报；模板中真实指令不受影响。
 */

const scriptPath = fileURLToPath(import.meta.url)
const defaultRoot = resolve(dirname(scriptPath), '..')
const ALLOWED = 'src/richtext/SafeRichText.vue'
const SCRIPT_BLOCK = /(<script(?=[\s>])[^>]*>)([\s\S]*?)(<\/script\s*>)/gi
const HTML_COMMENT = /<!--[\s\S]*?-->/g

// 这些关键字后面允许出现正则字面量（如 `return /re/`、`/=`）。
const REGEX_PREFIX_KEYWORDS = new Set([
  'return',
  'throw',
  'case',
  'delete',
  'void',
  'typeof',
  'instanceof',
  'in',
  'of',
  'new',
  'yield',
  'await',
  'else',
  'do',
])

const CONTROL_PAREN_KEYWORDS = new Set(['if', 'while', 'for', 'with', 'switch', 'catch'])

// 这些标点后面允许出现正则字面量；`)`、`]`、`.` 等后面是除法。
const REGEX_PREFIX_PUNCTUATORS = new Set([
  '(',
  '[',
  '{',
  ',',
  ';',
  ':',
  '=',
  '!',
  '?',
  '&',
  '|',
  '+',
  '-',
  '*',
  '%',
  '^',
  '~',
  '<',
  '>',
  '/',
])

function vueFiles(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
    const path = join(directory, entry.name)
    if (entry.isDirectory()) return vueFiles(path)
    return entry.isFile() && entry.name.endsWith('.vue') ? [path] : []
  })
}

// 小词法：剥离 JS/TS 注释并遮蔽字符串/模板/正则字面量内容，返回只剩代码形状的文本。
// 遮蔽字面量内容后，正则/字符串里的 `v-html` 不会被误判，正则里的 `//` 也不会吞掉同行代码。
function maskJs(source) {
  const length = source.length
  const regexPrefixKeywords = REGEX_PREFIX_KEYWORDS
  const regexPrefixPunctuators = REGEX_PREFIX_PUNCTUATORS

  function readQuoted(index, quote) {
    let i = index + 1
    while (i < length) {
      const ch = source[i]
      if (ch === '\\') {
        i += 2
        continue
      }
      if (ch === quote) {
        i += 1
        break
      }
      if (ch === '\n' || ch === '\r') break
      i += 1
    }
    return { text: `${quote}${quote}`, next: Math.min(i, length) }
  }

  function readTemplate(index) {
    let i = index + 1
    while (i < length) {
      const ch = source[i]
      if (ch === '\\') {
        i += 2
        continue
      }
      if (ch === '`') {
        return { text: '``', next: i + 1 }
      }
      if (ch === '$' && source[i + 1] === '{') {
        const expression = readCode(i + 2, true)
        i = expression.next
        if (!expression.closed) {
          return { text: '``', next: Math.min(i, length) }
        }
        continue
      }
      i += 1
    }
    return { text: '``', next: length }
  }

  function readRegex(index) {
    let i = index + 1
    let inClass = false
    while (i < length) {
      const ch = source[i]
      if (ch === '\\') {
        i += 2
        continue
      }
      if (ch === '\n' || ch === '\r') break
      if (ch === '[') {
        inClass = true
        i += 1
        continue
      }
      if (ch === ']' && inClass) {
        inClass = false
        i += 1
        continue
      }
      if (ch === '/' && !inClass) {
        i += 1
        while (i < length && /[A-Za-z]/.test(source[i])) i += 1
        return { text: '/re/', next: i }
      }
      i += 1
    }
    // 没有闭合斜杠时按普通除号处理，避免吞并发符后的内容。
    return { text: '/', next: index + 1 }
  }

  function readCode(start, stopAtClosingBrace) {
    let out = ''
    let i = start
    let braceDepth = 0
    let canStartRegex = true
    let pendingControlParen = false
    const controlParenStack = []
    while (i < length) {
      const ch = source[i]
      const next = source[i + 1]
      if (stopAtClosingBrace && ch === '}' && braceDepth === 0) {
        return { text: out, next: i + 1, closed: true }
      }
      if (/\s/.test(ch)) {
        out += ch
        i += 1
        continue
      }
      if (ch === '/' && next === '/') {
        i += 2
        while (i < length && source[i] !== '\n' && source[i] !== '\r') i += 1
        continue
      }
      if (ch === '/' && next === '*') {
        i += 2
        while (i < length && !(source[i] === '*' && source[i + 1] === '/')) i += 1
        i = Math.min(i + 2, length)
        continue
      }
      if (ch === "'" || ch === '"') {
        const quoted = readQuoted(i, ch)
        out += quoted.text
        i = quoted.next
        canStartRegex = false
        continue
      }
      if (ch === '`') {
        const template = readTemplate(i)
        out += template.text
        i = template.next
        canStartRegex = false
        continue
      }
      if (ch === '/' && canStartRegex) {
        const regex = readRegex(i)
        out += regex.text
        i = regex.next
        canStartRegex = false
        continue
      }
      if (/[A-Za-z_$]/.test(ch)) {
        let j = i + 1
        while (j < length && /[A-Za-z0-9_$]/.test(source[j])) j += 1
        const word = source.slice(i, j)
        out += word
        i = j
        pendingControlParen = CONTROL_PAREN_KEYWORDS.has(word)
        canStartRegex = regexPrefixKeywords.has(word)
        continue
      }
      if (/[0-9]/.test(ch)) {
        let j = i + 1
        while (j < length && /[0-9A-Za-z_.]/.test(source[j])) j += 1
        out += source.slice(i, j)
        i = j
        canStartRegex = false
        continue
      }
      if (ch === '(') {
        controlParenStack.push(pendingControlParen)
        pendingControlParen = false
        out += ch
        i += 1
        canStartRegex = true
        continue
      }
      if (ch === ')') {
        const wasControl = controlParenStack.pop() ?? false
        pendingControlParen = false
        out += ch
        i += 1
        canStartRegex = wasControl
        continue
      }
      if (ch === '{') {
        braceDepth += 1
        pendingControlParen = false
        out += ch
        i += 1
        canStartRegex = true
        continue
      }
      if (ch === '}') {
        if (stopAtClosingBrace && braceDepth === 0) {
          return { text: out, next: i + 1, closed: true }
        }
        if (braceDepth > 0) braceDepth -= 1
        pendingControlParen = false
        out += ch
        i += 1
        canStartRegex = true
        continue
      }
      if ((ch === '+' && next === '+') || (ch === '-' && next === '-')) {
        out += ch + next
        i += 2
        canStartRegex = false
        continue
      }
      pendingControlParen = false
      out += ch
      i += 1
      if (ch === ']' || ch === '.') {
        canStartRegex = false
      } else {
        canStartRegex = regexPrefixPunctuators.has(ch)
      }
    }
    return { text: out, next: length, closed: false }
  }

  return readCode(0, false).text
}

// 注释替换成空白而不是删除：删除会把注释两侧的字符拼在一起，`<!<!-- x -->--` 会重新拼出
// `<!--` 并把后面的真实指令吞进假注释；空白保持源边界，也不触发 CodeQL
// js/incomplete-multi-character-sanitization（替换值非空）。
function stripComments(text) {
  return text
    .replace(SCRIPT_BLOCK, (_, open, body, close) => `${open}${maskJs(body)}${close}`)
    .replace(HTML_COMMENT, ' ')
}

function mentionsVHtml(text) {
  return stripComments(text).includes('v-html')
}

function runCli(root) {
  const result = spawnSync(process.execPath, [scriptPath, '--root', root], {
    encoding: 'utf8',
  })
  return {
    status: result.status,
    output: `${result.stdout ?? ''}${result.stderr ?? ''}`,
  }
}

function writeVue(root, relativePath, source) {
  const target = join(root, relativePath)
  mkdirSync(dirname(target), { recursive: true })
  writeFileSync(target, source)
}

// CLI 级正反自证：真正起子进程跑本脚本的命令行入口，而不是只测进程内辅助函数。
function runSelfTest() {
  const cases = [
    {
      name: '注释/正则/字面量内的 v-html 不告警',
      expectCode: 0,
      files: {
        'src/views/Green.vue':
          '<template>\n' +
          '  <!-- <div v-html="html"></div> -->\n' +
          '  <div>ok</div>\n' +
          '</template>\n' +
          '<script setup lang="ts">\n' +
          '// 不使用 v-html\n' +
          '/* 禁止 v-html 注入 */\n' +
          'const urlPattern = /https?:\\/\\/[^/]+/\n' +
          'const directivePattern = /v-html/\n' +
          "const text = '// v-html'\n" +
          'const template = `v-html // ${urlPattern.source}`\n' +
          'export { directivePattern, text, template }\n' +
          '</script>\n',
      },
      expectOutput: /v-html ok/,
    },
    {
      name: '允许的 SafeRichText.vue 仍放行',
      expectCode: 0,
      files: {
        'src/richtext/SafeRichText.vue': '<template><div v-html="html"></div></template>\n',
      },
      expectOutput: /v-html ok/,
    },
    {
      name: '模板中的真实 v-html 必红并点名文件',
      expectCode: 1,
      files: {
        'src/views/Bad.vue': '<template><div v-html="html"></div></template>\n',
      },
      expectOutput: /src\/views\/Bad\.vue/,
    },
    {
      name: '同行的正则字面量不吞掉模板真实 v-html',
      expectCode: 1,
      files: {
        'src/views/RegexLine.vue':
          '<script setup>const pattern = /https?:\\/\\//; const safe = 1</script><template><div v-html="safe"></div></template>\n',
      },
      expectOutput: /src\/views\/RegexLine\.vue/,
    },
    {
      name: 'script 结束标签带空白时仍遮蔽注释里的 v-html',
      expectCode: 0,
      files: {
        'src/views/SpacedScriptEnd.vue':
          '<template><div>ok</div></template>\n' +
          '<script setup lang="ts">\n' +
          '// 不使用 v-html\n' +
          '</script >\n',
      },
      expectOutput: /v-html ok/,
    },
    {
      name: '注释替换为空白，不制造新注释吞掉真实 v-html',
      expectCode: 1,
      files: {
        'src/views/CommentBoundary.vue':
          '<template><div title="<!<!-- inner -->--"><span v-html="html"></span></div> --></template>\n',
      },
      expectOutput: /src\/views\/CommentBoundary\.vue/,
    },
    {
      name: '脚本内字符串里的 </script-foo> 不提前结束 script 块',
      expectCode: 0,
      files: {
        'src/views/ScriptLikeText.vue':
          '<script setup lang="ts">const marker = "</script-foo>"; const directive = "v-html";</script>\n',
      },
      expectOutput: /v-html ok/,
    },
  ]
  const failures = []
  for (const item of cases) {
    const root = mkdtempSync(join(tmpdir(), 'check-v-html-selftest-'))
    try {
      for (const [file, source] of Object.entries(item.files)) writeVue(root, file, source)
      const result = runCli(root)
      if (result.status !== item.expectCode) {
        failures.push(
          `${item.name}：期望退出码 ${item.expectCode}，实际 ${result.status}\n${result.output}`,
        )
        continue
      }
      if (item.expectOutput && !item.expectOutput.test(result.output)) {
        failures.push(
          `${item.name}：输出未匹配 ${item.expectOutput}\n${result.output.slice(0, 400)}`,
        )
      }
    } finally {
      rmSync(root, { recursive: true, force: true })
    }
  }
  if (failures.length) {
    console.error('check-v-html 自测失败：')
    for (const failure of failures) console.error(`  - ${failure}`)
    return 1
  }
  console.log(`check-v-html self-test ok (${cases.length} CLI cases)`)
  return 0
}

const args = process.argv.slice(2)
if (args.includes('--self-test')) {
  process.exitCode = runSelfTest()
} else {
  const rootIndex = args.indexOf('--root')
  const root = rootIndex >= 0 ? resolve(args[rootIndex + 1]) : defaultRoot
  const srcRoot = join(root, 'src')
  const offenders = vueFiles(srcRoot)
    .map((path) => ({ path, text: readFileSync(path, 'utf8') }))
    .filter(({ path }) => relative(root, path).split(sep).join('/') !== ALLOWED)
    .filter(({ text }) => mentionsVHtml(text))
    .map(({ path }) => relative(root, path).split(sep).join('/'))

  if (offenders.length) {
    console.error('v-html 守卫失败：公告正文之外出现了 v-html 渲染面：')
    for (const path of offenders) console.error(`  - ${path}`)
    console.error(`唯一允许的渲染面是 ${ALLOWED}（ADR 0028/0055）。`)
    process.exit(1)
  }

  console.log(`v-html ok (only ${ALLOWED})`)
}
