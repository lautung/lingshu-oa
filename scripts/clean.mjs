#!/usr/bin/env node
// 只清理项目构建产物与测试报告（#613 T04）：保留依赖目录、Nx 缓存、数据卷与其它 worktree。
import { existsSync, readdirSync, rmSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const targets = [
  'web/dist',
  'web/coverage',
  'web/test-results',
  'web/playwright-report',
  'perf/results',
  'perf/snapshot',
]

const serverRoot = join(root, 'server')
if (existsSync(serverRoot)) {
  for (const entry of readdirSync(serverRoot, { withFileTypes: true })) {
    if (!entry.isDirectory()) continue
    const target = join('server', entry.name, 'target')
    if (existsSync(join(root, target))) targets.push(target)
  }
}

const removed = []
for (const target of targets) {
  const absolute = join(root, target)
  if (!existsSync(absolute)) continue
  rmSync(absolute, { recursive: true, force: true })
  removed.push(target)
}

console.log(
  removed.length > 0 ? `clean ok (removed ${removed.length} paths)` : 'clean ok (nothing to clean)',
)
