#!/usr/bin/env node
// CI 工作流门禁（#613 T14/T15）：静态核对四条工作流的职责、必需检查名、门禁语义、
// 手动枚举、缓存边界、信任边界、Nx 任务复用与 Job Summary 接线，防止退化。
import { readFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const errors = []
const read = (rel) => readFileSync(join(repoRoot, rel), 'utf8')

const workflows = {
  ci: read('.github/workflows/ci.yml'),
  regression: read('.github/workflows/regression.yml'),
  security: read('.github/workflows/security.yml'),
  release: read('.github/workflows/release.yml'),
}

function expect(condition, message) {
  if (!condition) errors.push(message)
}

// 1. 四条工作流各司其职
for (const [name, text] of Object.entries(workflows)) {
  expect(text.startsWith('name:'), `${name}.yml 缺少 name`)
}

// 2. 必需检查名保持不变（分支保护引用它们）
expect(
  workflows.ci.includes('name: Backend tests and package'),
  'ci.yml 缺少必需检查名 Backend tests and package',
)
expect(
  workflows.ci.includes('name: Frontend quality, smoke tests, and build'),
  'ci.yml 缺少必需检查名 Frontend quality, smoke tests, and build',
)

// 3. 并发策略：连推取消、跨 PR 隔离、发布不可取消
expect(
  /concurrency:\s*\n\s*group:\s*ci-\$\{\{\s*github\.ref\s*\}\}\s*\n\s*cancel-in-progress:\s*true/.test(
    workflows.ci,
  ),
  'ci.yml 应使用 concurrency ci-${{ github.ref }} 且 cancel-in-progress: true',
)
expect(
  /concurrency:\s*\n\s*group:\s*regression-\$\{\{\s*github\.ref\s*\}\}\s*\n\s*cancel-in-progress:\s*true/.test(
    workflows.regression,
  ),
  'regression.yml 应使用 concurrency regression-${{ github.ref }} 且 cancel-in-progress: true',
)
expect(
  /concurrency:\s*\n\s*group:\s*release-\$\{\{\s*github\.ref\s*\}\}\s*\n\s*cancel-in-progress:\s*false/.test(
    workflows.release,
  ),
  'release.yml 必须 concurrency release-${{ github.ref }} 且 cancel-in-progress: false（防重复发布）',
)
expect(
  /concurrency:\s*\n\s*group:\s*security-regression\s*\n\s*cancel-in-progress:\s*true/.test(
    workflows.security,
  ),
  'security.yml 应使用固定 security-regression 并发组',
)

// 4. Draft / 文档-only / fail-closed 语义保持
expect(
  workflows.ci.includes('github.event.pull_request.draft == false'),
  'ci.yml 应保留 draft PR 不运行门禁的 job 级条件（ADR 0070）',
)
expect(
  workflows.ci.includes("needs.changes.result != 'success'") &&
    workflows.ci.includes("needs.changes.outputs.code != 'false'"),
  'ci.yml 应保留 changes fail-closed（changes 失败/输出缺失时照跑全量，#536）',
)
expect(
  workflows.ci.includes("'!docs/**'") && workflows.ci.includes("'!**/*.md'"),
  'ci.yml 应保留文档-only 跳过规则',
)

// 5. 手动入口只接受枚举，不接受任意命令输入
const ci = workflows.ci
expect(ci.includes('workflow_dispatch:'), 'ci.yml 缺少 workflow_dispatch 手动入口')
expect(ci.includes('type: choice'), 'ci.yml 手动入口 mode 必须是枚举 choice')
const options = [...ci.matchAll(/^\s{10}-\s+(affected|full|fresh|regression|benchmark)\s*$/gm)].map(
  (m) => m[1],
)
expect(
  ['affected', 'full', 'fresh', 'regression', 'benchmark'].every((mode) => options.includes(mode)),
  `ci.yml 手动枚举应包含 affected/full/fresh/regression/benchmark，实际：${options.join(',')}`,
)
expect(new Set(options).size === 5, `ci.yml 手动枚举应恰好 5 项，实际：${options.join(',')}`)
expect(
  !/run:\s*\$\{\{\s*inputs\./.test(ci),
  'ci.yml 的 run 步骤禁止直接插值 inputs.*（只能走枚举 + env 比较）',
)
// 逐行扫描 run 块：不允许块内出现 inputs.*
{
  const lines = ci.split('\n')
  let inRun = false
  let runIndent = 0
  for (let i = 0; i < lines.length; i += 1) {
    const line = lines[i]
    const runMatch = /^(\s*)run:\s*(\|.*)?$/.exec(line)
    if (runMatch) {
      inRun = Boolean(runMatch[2])
      runIndent = runMatch[1].length
      continue
    }
    if (inRun) {
      const trimmed = line.trim()
      if (trimmed === '' || line.search(/\S/) > runIndent) {
        if (trimmed.includes('inputs.')) {
          errors.push(`ci.yml 第 ${i + 1} 行 run 块内出现 inputs.* 插值`)
        }
        continue
      }
      inRun = false
    }
  }
}
expect(ci.includes('manual-affected:'), 'ci.yml 缺少 mode=affected 手动 job')
expect(
  /manual-affected:[\s\S]*?inputs\.mode == 'affected'/.test(ci),
  'manual-affected job 应绑定 inputs.mode == affected',
)
expect(ci.includes('manual-regression:'), 'ci.yml 缺少 mode=regression 手动 job')
expect(ci.includes('manual-benchmark:'), 'ci.yml 缺少 mode=benchmark 手动 job')
expect(
  ci.includes('node scripts/check.mjs --base origin/dev'),
  'manual-affected 应走 scripts/check.mjs',
)
expect(
  ci.includes('./scripts/test-round.sh ci-stack'),
  'manual-regression 应走 scripts/test-round.sh ci-stack',
)
expect(ci.includes('scripts/bench.mjs run B10'), 'manual-benchmark 应走 scripts/bench.mjs（B10）')

// 6. 所有 actions 固定 SHA（注释可带 tag）
for (const [name, text] of Object.entries(workflows)) {
  for (const match of text.matchAll(/^\s*(?:-\s*)?uses:\s*(\S+)/gm)) {
    const ref = match[1]
    if (ref.startsWith('./')) continue
    expect(/^[^@\s]+@[0-9a-f]{40}$/.test(ref), `${name}.yml 的 action 未固定 40 位 SHA：${ref}`)
  }
}

// 7. 最小权限：顶层只读；写权限只在 release publish job
for (const [name, text] of Object.entries(workflows)) {
  const topPermissions = /^permissions:\s*\n([\s\S]*?)(?=\n\S)/m.exec(text)
  expect(Boolean(topPermissions), `${name}.yml 缺少顶层 permissions`)
  if (topPermissions) {
    expect(!/write/.test(topPermissions[1]), `${name}.yml 顶层 permissions 不应含 write`)
  }
}
const publishJob = /publish:([\s\S]*)$/.exec(workflows.release)
expect(Boolean(publishJob), 'release.yml 缺少 publish job')
if (publishJob) {
  expect(publishJob[1].includes('packages: write'), 'release publish job 应声明 packages: write')
  expect(publishJob[1].includes('contents: write'), 'release publish job 应声明 contents: write')
}
for (const name of ['ci', 'regression', 'security']) {
  expect(!/\bpermissions:[\s\S]*?write/.test(workflows[name]), `${name}.yml 不应出现写权限`)
}

// 8. 缓存边界：根与 web 锁文件分别配置、Maven、Playwright、ZAP、Buildx
expect(
  /cache-dependency-path:\s*package-lock\.json\s*\n/.test(ci),
  'ci.yml backend 应只按根 package-lock.json 缓存根依赖',
)
expect(
  /cache-dependency-path:\s*\|\s*\n\s*package-lock\.json\s*\n\s*web\/package-lock\.json/.test(ci),
  'ci.yml frontend 应同时按根与 web 锁文件缓存（两个 npm ci）',
)
expect(
  ci.includes('server/pom.xml') && ci.includes('server/**/pom.xml'),
  'ci.yml 应缓存 Maven（server POM）',
)
expect(
  workflows.security.includes('zap-${{ runner.os }}-${{ env.ZAP_VERSION }}-${{ env.ZAP_SHA256 }}'),
  'security.yml 应保留 ZAP 缓存（键含版本与 SHA256）',
)
const bake = read('docker-bake.hcl')
expect(
  workflows.regression.includes('docker/bake-action@') &&
    workflows.regression.includes('files: docker-bake.hcl'),
  'regression.yml 应通过 docker/bake-action 并行构建镜像（#613 T16）',
)
expect(
  bake.includes('cache-from = ["type=gha,scope=server"]') &&
    bake.includes('cache-from = ["type=gha,scope=web"]') &&
    bake.includes('cache-to   = ["type=gha,mode=max,scope=server"]') &&
    bake.includes('cache-to   = ["type=gha,mode=max,scope=web"]'),
  'docker-bake.hcl 应保留 server/web 两个 GHA 缓存 scope',
)
expect(
  workflows.security.includes('cache-from: type=gha,scope=server') &&
    workflows.security.includes('cache-from: type=gha,scope=web'),
  'security.yml 应保留 Buildx GHA 缓存（scope server/web）',
)
expect(
  workflows.release.includes('cache-from: type=gha,scope=server') &&
    workflows.release.includes('cache-from: type=gha,scope=web'),
  'release.yml 应保留 Buildx GHA 缓存（scope server/web）',
)

// 9. 信任边界：不可信 PR 不能注入任务缓存/发布；无特权触发器
for (const [name, text] of Object.entries(workflows)) {
  expect(
    !/pull_request_target|issue_comment|workflow_run:/.test(text),
    `${name}.yml 不应使用特权触发器（pull_request_target/issue_comment/workflow_run）`,
  )
  expect(
    !/^\s*(?:path|key):.*\.nx\b/m.test(text),
    `${name}.yml 不应缓存/恢复 .nx 任务缓存（防不可信 PR 注入）`,
  )
}
expect(
  !/secrets\.(?!GITHUB_TOKEN)/.test(ci),
  'ci.yml 不应引用除 GITHUB_TOKEN 之外的 secrets（防止不可信 PR 读取）',
)

// 10. Actions 复用 Nx 任务 + 原生回退保留
expect(ci.includes('npx nx run server:verify'), 'ci.yml backend 应复用 Nx server:verify')
expect(ci.includes('npx nx run web:verify-ci'), 'ci.yml frontend 应复用 Nx web:verify-ci')
expect(ci.includes('npx nx run web:build'), 'ci.yml frontend 应通过 Nx web:build 复用类型检查')
expect(ci.includes('npm ci --no-audit --no-fund'), 'ci.yml 应安装根工程依赖（Nx）')
// #646：真实 PostgreSQL 任务进入 backend 门禁，TZ 与本地一致，Nx 目标显式禁用结果缓存。
expect(ci.includes('npx nx run server:db-verify'), 'ci.yml backend 应运行 server:db-verify')
expect(
  ci.includes('npx nx run server:db-integration'),
  'ci.yml backend 应运行 server:db-integration',
)
expect(
  /- name: Verify PostgreSQL baseline on real database\n\s+env:\n\s+TZ: Asia\/Shanghai/.test(ci) &&
    /- name: Run PostgreSQL integration suites\n\s+env:\n\s+TZ: Asia\/Shanghai/.test(ci),
  'ci.yml 真实 PostgreSQL 任务应设置 TZ: Asia/Shanghai',
)
const serverProject = JSON.parse(read('server/project.json'))
for (const target of ['db-verify', 'db-integration']) {
  expect(
    serverProject.targets?.[target]?.cache === false,
    `server/project.json 的 ${target} 必须显式 cache: false（真实数据库任务禁用结果缓存）`,
  )
}
// 真栈 Regression/Security 复用 compose.yaml，切换后应自动使用 PostgreSQL，旧 mysql 服务不得回流。
const demoCompose = read('compose.yaml')
expect(demoCompose.includes('  postgres:'), 'compose.yaml 应声明 postgres 服务（真栈 CI 使用）')
expect(!/^ {2}mysql:/m.test(demoCompose), 'compose.yaml 不应再声明 mysql 服务')
expect(
  workflows.regression.includes('COMPOSE_PROJECT_NAME: regression') &&
    workflows.security.includes('COMPOSE_PROJECT_NAME: security'),
  'regression/security workflow 应保留固定 COMPOSE_PROJECT_NAME（镜像名匹配 compose）',
)

// 11. 摘要接线（Q41）：backend/frontend 都有 always 摘要，且读取 affected 观察结果
expect(
  (ci.match(/node scripts\/ci-summary\.mjs/g) || []).length >= 3,
  'ci.yml 应在 backend/frontend 与手动 job 写入 CI 摘要',
)
expect(
  /- name: Write CI summary\n\s+if: always\(\)/.test(ci),
  'ci.yml 的 CI 摘要步骤必须 if: always()（失败也输出）',
)
expect(
  ci.includes('CI_AFFECTED_JSON: ${{ needs.changes.outputs.affected }}'),
  'ci.yml 应把 affected 观察结果传入摘要（仅摘要，不影响门禁）',
)
{
  // affected 结果不得进入任何 if: 条件（观察阶段不缩范围）
  const lines = ci.split('\n')
  for (let i = 0; i < lines.length; i += 1) {
    if (lines[i].includes('outputs.affected') && /if:/.test(lines[i])) {
      errors.push(
        `ci.yml 第 ${i + 1} 行：affected 结果不得影响 job/step 的 if 条件（T15 观察阶段）`,
      )
    }
  }
}

// 12. T13：冒烟复用构建产物（preview）且构建在冒烟之前；workers 显式可调
const buildIndex = ci.indexOf('- name: Build frontend')
const smokeIndex = ci.indexOf('- name: Run Playwright smoke tests')
expect(
  buildIndex >= 0 && smokeIndex >= 0 && buildIndex < smokeIndex,
  'ci.yml 应先构建再跑 Playwright 冒烟（preview 模式）',
)
expect(ci.includes('E2E_PREVIEW: "1"'), 'ci.yml 冒烟应使用已构建产物（E2E_PREVIEW=1）')
expect(ci.includes('PLAYWRIGHT_WORKERS:'), 'ci.yml 冒烟应显式配置 PLAYWRIGHT_WORKERS')

// 13. T15 观察接线 + T14 计时包装
expect(ci.includes('node scripts/ci-affected.mjs'), 'ci.yml 应运行 ci-affected 观察')
expect(
  /- name: Compute affected plan \(observe\)[\s\S]*?continue-on-error: true/.test(ci),
  'affected 观察步骤必须 continue-on-error（检测失败不阻断门禁）',
)
expect(
  ci.includes('scripts/ci-run.mjs --name backend-verify') &&
    ci.includes('scripts/ci-run.mjs --name frontend-verify') &&
    ci.includes('scripts/ci-run.mjs --name frontend-smoke'),
  'ci.yml 关键阶段应用 ci-run.mjs 记录耗时',
)

// 14. Security 周期 + 实际扫描
expect(
  /cron:\s*"0 3 \* \* 1"/.test(workflows.security),
  'security.yml 应保留每周一 03:00 UTC 定时任务',
)
expect(
  workflows.security.includes('test-round.sh ci-security'),
  'security.yml 应实际执行安全扫描套件',
)

if (errors.length > 0) {
  console.error('CI 工作流门禁失败：')
  for (const error of errors) console.error(`  - ${error}`)
  process.exit(1)
}

console.log(
  'ci workflows ok (required checks, draft/docs/fail-closed, manual enum, caches, trust, Nx, summary)',
)
