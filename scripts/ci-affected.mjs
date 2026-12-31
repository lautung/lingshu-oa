#!/usr/bin/env node
// CI affected 观察（#613 T15）：计算 PR / push 的影响范围并把选择结果写入摘要数据，
// 观察阶段仍执行完整门禁（不缩减必需检查）；任何基准/检测失败都回退全量并说明原因。
//
// 用法：node scripts/ci-affected.mjs [--event pull_request|push|workflow_dispatch]
//        [--base-ref dev] [--out .ci-metrics/affected.json] [--github-output affected]
//
// 基准规则（#613 Q12）：
// - PR：目标分支共同祖先（git merge-base HEAD origin/<base_ref>）
// - push：上次同分支成功验证的 CI 提交（GitHub Actions API），不可达/找不到时回退 event.before
// - 首次/浅历史/基准缺失/检测失败/无法分类：回退全量
import { spawnSync } from 'node:child_process'
import { appendFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const scriptRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')

function parseArgs(argv) {
  const flags = {}
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index]
    if (!arg.startsWith('--')) continue
    const eq = arg.indexOf('=')
    if (eq > 0) flags[arg.slice(2, eq)] = arg.slice(eq + 1)
    else {
      const key = arg.slice(2)
      if (key === 'help') flags.help = true
      else flags[key] = argv[++index]
    }
  }
  return flags
}

function git(root, args) {
  const result = spawnSync('git', args, { cwd: root, encoding: 'utf8' })
  return {
    ok: result.status === 0,
    stdout: (result.stdout ?? '').trim(),
    stderr: result.stderr ?? '',
  }
}

function isAncestor(root, candidate, head = 'HEAD') {
  return git(root, ['merge-base', '--is-ancestor', candidate, head]).ok
}

const GITHUB_API = (process.env.GITHUB_API_URL || 'https://api.github.com').replace(/\/$/, '')

async function previousSuccessfulPushCommit(root, repository, branch, token, currentSha) {
  if (!repository || !token || !branch) return null
  const url = `${GITHUB_API}/repos/${repository}/actions/workflows/ci.yml/runs?branch=${encodeURIComponent(branch)}&status=success&per_page=20`
  try {
    const response = await fetch(url, {
      headers: {
        Authorization: `Bearer ${token}`,
        Accept: 'application/vnd.github+json',
        'User-Agent': 'lingshu-oa-ci-affected',
      },
    })
    if (!response.ok()) return null
    const payload = await response.json()
    const runs = Array.isArray(payload?.workflow_runs) ? payload.workflow_runs : []
    for (const run of runs) {
      const sha = run?.head_sha
      if (!sha || sha === currentSha) continue
      if (isAncestor(root, sha)) return sha
    }
    return null
  } catch {
    return null
  }
}

async function resolveBase(flags, root) {
  const event = flags.event || process.env.GITHUB_EVENT_NAME || 'workflow_dispatch'
  const baseRef = flags['base-ref'] || process.env.GITHUB_BASE_REF || 'dev'
  const branch = process.env.GITHUB_REF_NAME || ''
  const currentSha = process.env.GITHUB_SHA || ''
  if (event === 'pull_request' || event === 'pull_request_target') {
    const fetched = git(root, [
      'fetch',
      '--no-tags',
      'origin',
      `${baseRef}:refs/remotes/origin/${baseRef}`,
    ])
    if (!fetched.ok) return { base: null, baseSource: '基准缺失（无法获取目标分支）' }
    const mergeBase = git(root, ['merge-base', 'HEAD', `origin/${baseRef}`])
    if (!mergeBase.ok || !mergeBase.stdout) {
      return { base: null, baseSource: '基准不可达（无法计算与目标分支的共同祖先）' }
    }
    return { base: mergeBase.stdout, baseSource: `merge-base(HEAD, origin/${baseRef})`, event }
  }
  if (event === 'push') {
    const previous = await previousSuccessfulPushCommit(
      root,
      process.env.GITHUB_REPOSITORY,
      branch,
      process.env.GITHUB_TOKEN,
      currentSha,
    )
    if (previous) return { base: previous, baseSource: '上次同分支成功验证提交', event }
    const before = process.env.GITHUB_BEFORE
    if (
      before &&
      /^[0-9a-f]{40}$/i.test(before) &&
      !/^0+$/.test(before) &&
      isAncestor(root, before)
    ) {
      return { base: before, baseSource: 'event.before（未找到上次成功提交）', event }
    }
    return { base: null, baseSource: '基准缺失（首次推送或历史不足）', event }
  }
  const before = process.env.GITHUB_BEFORE
  if (
    before &&
    /^[0-9a-f]{40}$/i.test(before) &&
    !/^0+$/.test(before) &&
    isAncestor(root, before)
  ) {
    return { base: before, baseSource: 'event.before', event }
  }
  return { base: null, baseSource: `事件 ${event} 无可用基准（回退全量）`, event }
}

function runClassification(base, root) {
  const args = [join(scriptRoot, 'scripts', 'check.mjs'), '--dry-run', '--json', '--root', root]
  if (base) args.push('--base', base)
  const result = spawnSync(process.execPath, args, {
    cwd: root,
    encoding: 'utf8',
    timeout: 60000,
  })
  if (result.status !== 0) {
    return {
      mode: 'full',
      reason: `检测失败（check.mjs exit=${result.status}），回退全量`,
      projects: [],
      tasks: [],
      reasons: [],
    }
  }
  try {
    const parsed = JSON.parse(result.stdout)
    return {
      mode: parsed.mode ?? 'full',
      reason: parsed.reason ?? '',
      projects: parsed.projects ?? [],
      tasks: parsed.tasks ?? [],
      reasons: parsed.reasons ?? [],
      changes: (parsed.changes ?? []).map((change) => ({
        status: change.status,
        path: change.path,
        oldPath: change.oldPath,
      })),
    }
  } catch {
    return {
      mode: 'full',
      reason: '检测输出无法解析，回退全量',
      projects: [],
      tasks: [],
      reasons: [],
    }
  }
}

function fallbackResult(baseInfo, reason) {
  return {
    observe: true,
    event: baseInfo.event,
    base: baseInfo.base,
    baseSource: baseInfo.baseSource,
    mode: 'full',
    reason,
    projects: ['server', 'web', 'tooling', 'integration', 'perf'],
    tasks: [{ project: 'all', target: 'verify', command: 'sh ./scripts/verify.sh' }],
    reasons: [],
    fullGateExecuted: true,
  }
}

async function main() {
  const flags = parseArgs(process.argv.slice(2))
  if (flags.help) {
    console.log(
      '用法：node scripts/ci-affected.mjs [--event <event>] [--base-ref <ref>] [--out <file>] [--github-output <key>] [--root <dir>]',
    )
    return 0
  }
  const root = flags.root ? resolve(flags.root) : scriptRoot
  const baseInfo = await resolveBase(flags, root)
  let plan
  if (!baseInfo.base) {
    plan = fallbackResult(baseInfo, baseInfo.baseSource)
  } else {
    try {
      const classification = runClassification(baseInfo.base, root)
      plan = {
        observe: true,
        event: baseInfo.event,
        base: baseInfo.base,
        baseSource: baseInfo.baseSource,
        ...classification,
        fullGateExecuted: true,
      }
    } catch (error) {
      plan = fallbackResult(baseInfo, `检测异常（${error.message}），回退全量`)
    }
  }
  // 观察模式只输出选择与原因；不修改 go/no-go。全量门禁始终执行（切换需 T15 对照证据）。
  const outPath = flags.out ? resolve(flags.out) : join(root, '.ci-metrics/affected.json')
  mkdirSync(dirname(outPath), { recursive: true })
  writeFileSync(outPath, `${JSON.stringify(plan, null, 2)}\n`)
  if (flags['github-output']) {
    appendFileSync(
      process.env.GITHUB_OUTPUT || '/dev/null',
      `${flags['github-output']}=${JSON.stringify(plan)}\n`,
    )
  }
  console.log(
    `affected observe: mode=${plan.mode} base=${plan.base ?? 'none'}（${plan.baseSource}）`,
  )
  console.log(
    `projects=${(plan.projects || []).join(',') || '（无）'} tasks=${(plan.tasks || []).map((t) => `${t.project}:${t.target}`).join(' ') || '（无）'}`,
  )
  return 0
}

main()
  .then((code) => {
    process.exitCode = code
  })
  .catch((error) => {
    // 观察模式绝不因检测问题阻断门禁：写回退结果并成功退出。
    const fallback = {
      observe: true,
      event: process.env.GITHUB_EVENT_NAME || 'unknown',
      base: null,
      baseSource: `检测异常：${error.message}`,
      mode: 'full',
      reason: '检测异常，回退全量',
      projects: [],
      tasks: [],
      reasons: [],
      fullGateExecuted: true,
    }
    try {
      const outPath = resolve(scriptRoot, '.ci-metrics/affected.json')
      mkdirSync(dirname(outPath), { recursive: true })
      writeFileSync(outPath, `${JSON.stringify(fallback, null, 2)}\n`)
    } catch {
      // 忽略写失败
    }
    console.error(`ci-affected 回退全量：${error.message}`)
    process.exitCode = 0
  })
