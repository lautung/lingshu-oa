import { execFileSync } from 'node:child_process'
import { readFileSync, readdirSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import js from '@eslint/js'
import { ESLint } from 'eslint'
import globals from 'globals'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..')
const dirs = [
  join(root, 'scripts'),
  join(root, 'perf/ops'),
  join(root, 'server/sql'),
  join(root, '.githooks'),
]

// 变量名后紧跟非 ASCII 字符（例如中文全角括号）时，bash 会把该字符并进变量名。
// macOS 自带的 bash 3.2 在 set -u 下直接报 unbound variable，而 bash -n 查不出来。
const VAR_REFERENCE = /\$[A-Za-z_][A-Za-z0-9_]*/g

const errors = []
const files = []
const mjsFiles = []

const SHELL_SHEBANG = /^#!.*\b(?:ba)?sh\b/

for (const dir of dirs) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    if (!entry.isFile()) continue
    const path = join(dir, entry.name)

    const isHookScript =
      dir.endsWith('.githooks') &&
      !entry.name.includes('.') &&
      SHELL_SHEBANG.test(readFileSync(path, 'utf8').split('\n', 1)[0] ?? '')
    if (entry.name.endsWith('.sh') || isHookScript) {
      files.push(path)

      try {
        execFileSync('bash', ['-n', path], { stdio: 'pipe' })
      } catch (error) {
        const detail = error.stderr?.toString().trim() || error.message
        errors.push(`${relative(root, path)} 语法检查失败：${detail}`)
      }

      const lines = readFileSync(path, 'utf8').split('\n')
      lines.forEach((line, index) => {
        if (line.trimStart().startsWith('#')) return
        for (const match of line.matchAll(VAR_REFERENCE)) {
          const next = line[match.index + match[0].length]
          if (!next || next.charCodeAt(0) <= 0x7f) continue
          errors.push(
            `${relative(root, path)}:${index + 1} 变量名后紧跟非 ASCII 字符（写成 \${var}）：${match[0]}${next}`,
          )
        }
      })
    } else if (entry.name.endsWith('.mjs')) {
      // 仓库根脚本工具（安全扫描、合同断言检查等）只在特定轮次执行，语法错误
      // 若不在门禁拦截，就要到打真栈的那一轮才炸（retro 2026-11-01，#184 轮）。
      files.push(path)
      mjsFiles.push(path)

      try {
        execFileSync(process.execPath, ['--check', path], { stdio: 'pipe' })
      } catch (error) {
        const detail = error.stderr?.toString().trim() || error.message
        errors.push(`${relative(root, path)} 语法检查失败：${detail}`)
      }
    }
  }
}

if (mjsFiles.length) {
  // web/eslint.config.js 受限于 flat config base path，无法匹配 ../scripts/*.mjs；
  // 在这里直接对仓库根 .mjs 脚本跑同一套 @eslint/js recommended + Node globals 检查。
  const eslint = new ESLint({
    cwd: root,
    overrideConfigFile: true,
    overrideConfig: [js.configs.recommended, { languageOptions: { globals: globals.node } }],
  })
  const results = await eslint.lintFiles(mjsFiles)
  for (const result of results) {
    for (const msg of result.messages) {
      if (msg.severity !== 2) continue
      errors.push(
        `${relative(root, result.filePath)}:${msg.line} ${msg.ruleId ?? 'eslint'}：${msg.message}`,
      )
    }
  }
}

if (errors.length) {
  console.error('Shell / 根脚本检查失败：')
  for (const error of errors) console.error(`  - ${error}`)
  process.exit(1)
}

console.log(`shell ok (${files.length} scripts)`)
