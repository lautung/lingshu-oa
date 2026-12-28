#!/usr/bin/env node
import { readFileSync, readdirSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

/**
 * 守卫 ADR 0028/0055/0081：全仓只有一个 v-html 渲染面（公共富文本组件）。
 * ESLint 已对该文件关闭 `vue/no-v-html`；这里防止例外静默扩散到第二个文件。
 *
 * 只扫 `.vue` 模板（v-html 是模板指令），注释里提到它不算注入。
 * 扫描前剥离 HTML 注释与 `<script>` 内的 JS/TS 注释（#538），避免注释误报；
 * 模板中真实指令不受影响。
 */

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const srcRoot = join(root, 'src')
const ALLOWED = 'src/richtext/SafeRichText.vue'
const SCRIPT_BLOCK = /(<script\b[^>]*>)([\s\S]*?)(<\/script>)/gi
const HTML_COMMENT = /<!--[\s\S]*?-->/g

function vueFiles(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
    const path = join(directory, entry.name)
    if (entry.isDirectory()) return vueFiles(path)
    return entry.isFile() && entry.name.endsWith('.vue') ? [path] : []
  })
}

// 剥掉 JS/TS 注释，但保留字符串与模板字符串内容，避免把字符串里的 `//`（如 URL）当注释。
function stripJsComments(source) {
  let out = ''
  let index = 0
  while (index < source.length) {
    const char = source[index]
    const next = source[index + 1]
    if (char === "'" || char === '"' || char === '`') {
      const quote = char
      out += char
      index += 1
      while (index < source.length) {
        const current = source[index]
        out += current
        index += 1
        if (current === '\\') {
          if (index < source.length) {
            out += source[index]
            index += 1
          }
        } else if (current === quote) {
          break
        }
      }
      continue
    }
    if (char === '/' && next === '/') {
      index += 2
      while (index < source.length && source[index] !== '\n' && source[index] !== '\r') {
        index += 1
      }
      continue
    }
    if (char === '/' && next === '*') {
      index += 2
      while (index < source.length && !(source[index] === '*' && source[index + 1] === '/')) {
        index += 1
      }
      index = Math.min(index + 2, source.length)
      continue
    }
    out += char
    index += 1
  }
  return out
}

function stripComments(text) {
  return text
    .replace(SCRIPT_BLOCK, (_, open, body, close) => `${open}${stripJsComments(body)}${close}`)
    .replace(HTML_COMMENT, '')
}

function mentionsVHtml(text) {
  return stripComments(text).includes('v-html')
}

function runSelfTest() {
  const cases = [
    {
      name: 'HTML 注释内的 v-html 不告警',
      source: '<template>\n  <!-- <div v-html="html"></div> -->\n  <div>ok</div>\n</template>\n',
      expected: false,
    },
    {
      name: 'script 行注释内的 v-html 不告警',
      source:
        '<script setup lang="ts">\n' +
        '// 不使用 v-html\n' +
        "const url = 'http://example.com'\n" +
        '</script>\n<template><div>{{ url }}</div></template>\n',
      expected: false,
    },
    {
      name: 'script 块注释内的 v-html 不告警',
      source:
        '<script setup>\n' +
        '/* 禁止 v-html 注入 */\n' +
        'const value = 1\n' +
        '</script>\n<template><div>{{ value }}</div></template>\n',
      expected: false,
    },
    {
      name: '模板中的真实 v-html 仍告警',
      source: '<template><div v-html="html"></div></template>\n',
      expected: true,
    },
    {
      name: '同行前有 URL 字符串时真实 v-html 仍告警',
      source: '<template><a href="https://example.com" v-html="html"></a></template>\n',
      expected: true,
    },
    {
      name: 'HTML 注释后的真实 v-html 仍告警',
      source: '<template>\n<!-- comment -->\n<div v-html="html"></div>\n</template>\n',
      expected: true,
    },
    {
      name: 'script 字符串中的 // 不吞掉模板真实 v-html',
      source:
        '<script setup>\n' +
        'const href = "https://example.com"\n' +
        '</script>\n<template><div v-html="href"></div></template>\n',
      expected: true,
    },
    {
      name: 'JS 块注释结束后的模板 v-html 仍告警',
      source:
        '<script setup>\n' +
        '/*\n v-html\n*/\n' +
        'const value = 1\n' +
        '</script>\n<template><span v-html="value"></span></template>\n',
      expected: true,
    },
  ]
  const failures = []
  for (const item of cases) {
    const actual = mentionsVHtml(item.source)
    if (actual !== item.expected) {
      failures.push(`${item.name}：期望 ${item.expected}，实际 ${actual}`)
    }
  }
  if (failures.length) {
    console.error('check-v-html 自测失败：')
    for (const failure of failures) console.error(`  - ${failure}`)
    return 1
  }
  console.log(`check-v-html self-test ok (${cases.length} cases)`)
  return 0
}

if (process.argv.slice(2).includes('--self-test')) {
  process.exitCode = runSelfTest()
} else {
  const offenders = vueFiles(srcRoot)
    .map((path) => ({ path, text: readFileSync(path, 'utf8') }))
    .filter(({ path }) => relative(root, path) !== ALLOWED)
    .filter(({ text }) => mentionsVHtml(text))
    .map(({ path }) => relative(root, path))

  if (offenders.length) {
    console.error('v-html 守卫失败：公告正文之外出现了 v-html 渲染面：')
    for (const path of offenders) console.error(`  - ${path}`)
    console.error(`唯一允许的渲染面是 ${ALLOWED}（ADR 0028/0055）。`)
    process.exit(1)
  }

  console.log(`v-html ok (only ${ALLOWED})`)
}
