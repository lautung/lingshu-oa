#!/usr/bin/env node
// 前端类型检查与构建路径门禁（#613 T10）：
// - 单次类型检查后复用的纯构建路径（build:prod:vite）不重复 typecheck；
// - 独立生产构建（build:prod）仍执行 typecheck；
// - Nx web:build 依赖 typecheck 任务（每轮只跑一次）且调用纯构建；
// - CI frontend job：verify:ci 后只跑 build:prod:vite，不出现 npm run build:prod 的重复类型检查；
// - 静态检查带 ESLint/Prettier 本地缓存；Vitest 使用 vmThreads 复用每个 worker 的 jsdom。
import { readFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const errors = []

function read(rel) {
  return readFileSync(join(repoRoot, rel), 'utf8')
}

const pkg = JSON.parse(read('web/package.json'))
const scripts = pkg.scripts ?? {}

if (!scripts['build:prod']?.includes('npm run typecheck')) {
  errors.push(
    'web/package.json 的 build:prod 必须包含 npm run typecheck（独立生产构建仍做类型检查）',
  )
}
if (scripts['build:prod:vite'] !== 'vite build') {
  errors.push(
    `web/package.json 的 build:prod:vite 必须是纯 vite build（不含 typecheck），实际：${scripts['build:prod:vite']}`,
  )
}
if (!scripts['verify:static']?.includes('typecheck')) {
  errors.push('verify:static 必须包含 typecheck（单次类型检查路径）')
}
if (!scripts.lint?.includes('--cache')) {
  errors.push('web lint 应启用 ESLint 缓存（--cache）以降低重复静态检查成本')
}
if (!scripts['format:check']?.includes('--cache')) {
  errors.push('web format:check 应启用 Prettier 缓存（--cache）')
}

const webProject = JSON.parse(read('web/project.json'))
const buildTarget = webProject.targets?.build
if (!Array.isArray(buildTarget?.dependsOn) || !buildTarget.dependsOn.includes('typecheck')) {
  errors.push('Nx web:build 必须 dependsOn typecheck（共享单次类型检查任务）')
}
if (buildTarget?.options?.command !== 'npm run build:prod:vite') {
  errors.push(`Nx web:build 应调用纯构建 build:prod:vite，实际：${buildTarget?.options?.command}`)
}
if (buildTarget?.cache !== true) {
  errors.push('Nx web:build 应保留缓存白名单（cache: true）')
}

const ci = read('.github/workflows/ci.yml')
const frontendJobStart = ci.indexOf('  frontend:')
if (frontendJobStart < 0) {
  errors.push('.github/workflows/ci.yml 找不到 frontend job')
} else {
  const frontendJob = ci.slice(frontendJobStart)
  const verifyToken = frontendJob.includes('nx run web:verify-ci')
    ? 'nx run web:verify-ci'
    : 'npm run verify:ci'
  const buildToken = frontendJob.includes('nx run web:build')
    ? 'nx run web:build'
    : 'npm run build:prod:vite'
  if (!frontendJob.includes(verifyToken)) {
    errors.push('frontend job 应运行 verify:ci / nx web:verify-ci（含单次 typecheck 与覆盖率单测）')
  }
  if (!frontendJob.includes(buildToken)) {
    errors.push(
      'frontend job 的 Build frontend 应复用类型检查走纯构建（nx web:build / build:prod:vite）',
    )
  }
  if (/run:\s*npm run build:prod\s*$/m.test(frontendJob)) {
    errors.push('frontend job 不应再执行 npm run build:prod（同轮重复类型检查）')
  }
  const verifyIndex = frontendJob.indexOf(verifyToken)
  const viteIndex = frontendJob.indexOf(buildToken)
  if (verifyIndex < 0 || viteIndex < 0 || viteIndex < verifyIndex) {
    errors.push('纯构建必须在 verify:ci（类型检查）之后执行')
  }
}

const viteConfig = read('web/vite.config.js')
if (!/pool:\s*'vmThreads'/.test(viteConfig)) {
  errors.push(
    'web/vite.config.js 的 test.pool 应为 vmThreads（每 worker 复用 jsdom，保持逐文件隔离）',
  )
}

if (errors.length > 0) {
  console.error('前端构建/类型检查门禁失败：')
  for (const error of errors) console.error(`  - ${error}`)
  process.exit(1)
}

console.log('frontend build path ok (单次 typecheck 复用 + 独立构建仍检查 + vmThreads)')
