#!/usr/bin/env node
// CI 阶段计时包装（#613 T14）：运行命令、透传输出与退出码，并把阶段耗时写入
// $CI_METRICS_DIR/<name>.json 供 scripts/ci-summary.mjs 汇总到 Job Summary。
//
// 用法：node scripts/ci-run.mjs --name frontend-verify -- npx nx run web:verify-ci
import { spawnSync } from 'node:child_process'
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const scriptRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')

function parseArgs(argv) {
  const separator = argv.indexOf('--')
  const head = separator >= 0 ? argv.slice(0, separator) : argv
  const command = separator >= 0 ? argv.slice(separator + 1) : []
  let name = ''
  for (let index = 0; index < head.length; index += 1) {
    if (head[index] === '--name') name = head[++index]
  }
  return { name, command }
}

const { name, command } = parseArgs(process.argv.slice(2))
if (!name || command.length === 0) {
  console.error('用法：node scripts/ci-run.mjs --name <阶段名> -- <命令...>')
  process.exit(2)
}

const metricsDir = resolve(scriptRoot, process.env.CI_METRICS_DIR || '.ci-metrics')
mkdirSync(metricsDir, { recursive: true })

const started = Date.now()
const result = spawnSync(command[0], command.slice(1), {
  cwd: process.cwd(),
  stdio: 'inherit',
  env: process.env,
})
const ended = Date.now()
const ok = result.status === 0 && !result.error
const record = {
  name,
  ok,
  exitCode: result.status,
  signal: result.signal ?? null,
  startedAt: new Date(started).toISOString(),
  endedAt: new Date(ended).toISOString(),
  wallSeconds: Math.round((ended - started) / 100) / 10,
  error: result.error?.message ?? null,
}
const target = join(metricsDir, `${name.replace(/[^A-Za-z0-9._-]/g, '-')}.json`)
writeFileSync(target, `${JSON.stringify(record, null, 2)}\n`)

if (result.error) {
  console.error(`ci-run: 无法启动 ${command[0]}：${result.error.message}`)
  process.exit(1)
}
process.exit(result.status ?? 1)
