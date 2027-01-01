#!/usr/bin/env node
// Node 版本一致性检查（#613 T02）：
// 仓库只支持一个 Node 版本：.nvmrc、根 package.json engines、web/package.json engines 三处一致。
// `--require`（根 package.json 的 preinstall）或 CI=true 时，当前运行时版本不满足要求直接失败
// 并给出明确提示；交互式调用只提示不阻断，方便在错误版本上先看到原因。
import { readFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const strict =
  process.argv.includes('--require') ||
  process.env.NODE_VERSION_STRICT === '1' ||
  process.env.CI === 'true'

function fail(message) {
  console.error(`[node-version] ${message}`)
  process.exit(1)
}

function readJson(relativePath) {
  try {
    return JSON.parse(readFileSync(join(root, relativePath), 'utf8'))
  } catch (error) {
    return fail(`无法读取 ${relativePath}：${error.message}`)
  }
}

const pinned = readFileSync(join(root, '.nvmrc'), 'utf8').trim()
const pinnedMatch = /^(\d+)\.(\d+)\.(\d+)$/.exec(pinned)
if (!pinnedMatch) {
  fail(`.nvmrc 必须是精确三段版本（如 22.24.0），实际为 ${pinned}`)
}

const rootEngine = readJson('package.json').engines?.node
const webEngine = readJson('web/package.json').engines?.node
const expectedEngine = `^${pinned}`

if (rootEngine !== expectedEngine || webEngine !== expectedEngine) {
  fail(
    `Node 版本声明不一致：.nvmrc=${pinned} 期望 engines.node=${expectedEngine}，` +
      `根 package.json=${rootEngine ?? '（缺失）'}，web/package.json=${webEngine ?? '（缺失）'}；` +
      '三处必须一起改',
  )
}

const current = process.versions.node
const currentMatch = /^(\d+)\.(\d+)\.(\d+)/.exec(current)
const [major, minor, patch] = pinnedMatch.slice(1).map(Number)
const satisfies =
  currentMatch &&
  Number(currentMatch[1]) === major &&
  (Number(currentMatch[2]) > minor ||
    (Number(currentMatch[2]) === minor && Number(currentMatch[3]) >= patch))

if (!satisfies) {
  console.error(
    `[node-version] 当前 Node v${current} 不满足项目要求 ${expectedEngine}（.nvmrc=${pinned}）。` +
      `请安装并切换到 Node ${pinned}（例如 nvm use / fnm use），再重新执行当前命令。`,
  )
  if (strict) process.exit(1)
  process.exit(0)
}

if (process.argv.includes('--quiet')) process.exit(0)
console.log(`node version ok (v${current} 满足 ${expectedEngine})`)
