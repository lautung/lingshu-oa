#!/usr/bin/env node
// 发布产物校验与装配（#613 T17）：publish job 在构建/推送任何镜像之前运行，
// 核对标签、前后端版本、提交 SHA、同一运行来源与完整性，拒绝外部 PR、跨运行、
// 缺失或篡改产物；通过后把 jar 与 dist 装配到运行时 Dockerfile 读取的路径。
//
// 用法：node scripts/release-artifact-verify.mjs --artifact-dir <dir> --tag vX.Y.Z
//        --commit <sha> --run-id <id> --run-attempt <n> --event push [--assemble] [--root <repo>]
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import {
  copyFileSync,
  existsSync,
  lstatSync,
  mkdirSync,
  readdirSync,
  readFileSync,
  rmSync,
  statSync,
} from 'node:fs'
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
      if (['help', 'assemble'].includes(key)) flags[key] = true
      else flags[key] = argv[++index]
    }
  }
  return flags
}

function fail(message) {
  console.error(`release-artifact-verify: ${message}`)
  process.exit(1)
}

function sha256File(path) {
  return createHash('sha256').update(readFileSync(path)).digest('hex')
}

function readVersions(root) {
  const pkg = JSON.parse(readFileSync(join(root, 'web/package.json'), 'utf8'))
  const pom = readFileSync(join(root, 'server/pom.xml'), 'utf8')
  const revision = /<revision>\s*([^<\s]+)\s*<\/revision>/.exec(pom)?.[1]
  return { webVersion: String(pkg.version ?? ''), pomRevision: revision ?? '' }
}

function validateTarEntries(entries, failMessage) {
  if (entries.length === 0) failMessage('web-dist.tar.gz 为空归档')
  for (const entry of entries) {
    if (entry.startsWith('/')) failMessage(`归档包含绝对路径：${entry}`)
    const segments = entry.split('/')
    if (segments.includes('..')) failMessage(`归档包含路径穿越片段：${entry}`)
    const allowed =
      entry === 'dist' ||
      entry.startsWith('dist/') ||
      entry === 'nginx.conf.template' ||
      entry === './dist' ||
      entry.startsWith('./dist/') ||
      entry === './nginx.conf.template'
    if (!allowed) failMessage(`归档包含非预期条目：${entry}`)
  }
}

function validateTarEntryTypes(verboseLines, failMessage) {
  if (verboseLines.length === 0) failMessage('web-dist.tar.gz 为空归档')
  for (const line of verboseLines) {
    const type = line[0]
    if (type !== '-' && type !== 'd') {
      failMessage(`归档包含符号链接/特殊类型条目：${line.trim()}`)
    }
  }
}

function main() {
  const flags = parseArgs(process.argv.slice(2))
  if (flags.help) {
    console.log(
      '用法：node scripts/release-artifact-verify.mjs --artifact-dir <dir> --tag vX.Y.Z --commit <sha> --run-id <id> --run-attempt <n> --event push [--assemble] [--root <repo>]',
    )
    return 0
  }
  const root = flags.root ? resolve(flags.root) : scriptRoot
  const artifactDir = flags['artifact-dir'] ? resolve(flags['artifact-dir']) : null
  const tag = flags.tag ?? ''
  const commit = (flags.commit ?? '').toLowerCase()
  const runId = flags['run-id'] ?? ''
  const runAttempt = flags['run-attempt'] ?? ''
  const event = flags.event ?? process.env.GITHUB_EVENT_NAME ?? ''
  if (!artifactDir || !existsSync(artifactDir))
    fail(`产物目录不存在：${artifactDir ?? '（未提供）'}`)

  // 1. 来源校验：只接受 Release 标签 push 运行内的 validate 产物。
  if (event !== 'push') {
    fail(`拒绝外部/非标签事件产物：event=${event}（只接受标签 push）`)
  }
  const tagMatch = /^v(\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)$/.exec(tag)
  if (!tagMatch) fail(`标签非法：${tag}`)
  const version = tagMatch[1]
  if (!/^[0-9a-f]{40}$/.test(commit)) fail(`提交 SHA 非法：${flags.commit}`)
  if (!/^\d+$/.test(runId) || !/^\d+$/.test(runAttempt)) fail('run-id / run-attempt 必须是数字')

  const entries = readdirSync(artifactDir)
  for (const entry of entries) {
    if (entry === 'manifest.json' || entry === 'server.jar' || entry === 'web-dist.tar.gz') continue
    fail(`产物目录包含非预期条目：${entry}`)
  }
  for (const required of ['manifest.json', 'server.jar', 'web-dist.tar.gz']) {
    if (!entries.includes(required)) fail(`缺少发布产物：${required}`)
  }

  let manifest
  try {
    manifest = JSON.parse(readFileSync(join(artifactDir, 'manifest.json'), 'utf8'))
  } catch (error) {
    fail(`manifest.json 无法解析：${error.message}`)
  }
  if (manifest.schemaVersion !== 1)
    fail(`manifest schemaVersion 不受支持：${manifest.schemaVersion}`)
  if (manifest.tag !== tag) fail(`标签不一致：manifest=${manifest.tag} 当前=${tag}`)
  if (manifest.version !== version) fail(`版本不一致：manifest=${manifest.version} tag=${version}`)
  if (manifest.commit !== commit) fail(`提交不一致：manifest=${manifest.commit} 当前=${commit}`)
  if (String(manifest.runId) !== runId || String(manifest.runAttempt) !== runAttempt) {
    fail(
      `运行来源不一致（拒绝跨运行产物）：manifest=${manifest.runId}/${manifest.runAttempt} 当前=${runId}/${runAttempt}`,
    )
  }
  if (manifest.source?.workflow !== 'Release' || manifest.source?.job !== 'validate') {
    fail(`产物来源不是 Release/validate：${JSON.stringify(manifest.source)}`)
  }
  const { webVersion, pomRevision } = readVersions(root)
  if (webVersion !== version || pomRevision !== version) {
    fail(
      `项目版本与产物不一致：tag=${version} web/package.json=${webVersion} server/pom.xml <revision>=${pomRevision}`,
    )
  }

  const expected = {
    serverJar: 'server.jar',
    webDist: 'web-dist.tar.gz',
  }
  for (const [key, fileName] of Object.entries(expected)) {
    const artifact = manifest.artifacts?.[key]
    if (!artifact || artifact.file !== fileName) {
      fail(`manifest 缺少 ${key} 或文件名不符（期望 ${fileName}）`)
    }
    const absolute = join(artifactDir, fileName)
    const stat = lstatSync(absolute)
    if (!stat.isFile()) fail(`产物不是普通文件：${fileName}`)
    if (stat.size !== artifact.bytes) {
      fail(`产物大小不符：${fileName} manifest=${artifact.bytes} 实际=${stat.size}`)
    }
    const digest = sha256File(absolute)
    if (digest !== artifact.sha256) {
      fail(`产物校验和不符（可能被篡改）：${fileName} manifest=${artifact.sha256} 实际=${digest}`)
    }
  }

  // 2. 归档结构安全（防路径穿越）与可选装配。
  const list = spawnSync('tar', ['-tzf', join(artifactDir, 'web-dist.tar.gz')], {
    encoding: 'utf8',
  })
  if (list.status !== 0) fail(`web-dist.tar.gz 无法读取：${list.stderr || list.stdout}`)
  const tarEntries = list.stdout.split('\n').filter(Boolean)
  validateTarEntries(tarEntries, fail)
  const verbose = spawnSync('tar', ['-tvzf', join(artifactDir, 'web-dist.tar.gz')], {
    encoding: 'utf8',
  })
  if (verbose.status !== 0) fail(`web-dist.tar.gz 无法读取：${verbose.stderr || verbose.stdout}`)
  validateTarEntryTypes(verbose.stdout.split('\n').filter(Boolean), fail)

  if (flags.assemble) {
    const serverDir = join(root, 'server/lingshu-oa-server/target')
    mkdirSync(serverDir, { recursive: true })
    copyFileSync(join(artifactDir, 'server.jar'), join(serverDir, 'lingshu-oa-server.jar'))
    if (
      sha256File(join(serverDir, 'lingshu-oa-server.jar')) !== manifest.artifacts.serverJar.sha256
    ) {
      fail('装配后的服务端 jar 校验和不符')
    }
    rmSync(join(root, 'web/dist'), { recursive: true, force: true })
    const extract = spawnSync(
      'tar',
      ['-xzf', join(artifactDir, 'web-dist.tar.gz'), '-C', join(root, 'web')],
      { encoding: 'utf8' },
    )
    if (extract.status !== 0) fail(`装配前端产物失败：${extract.stderr || extract.stdout}`)
    if (!existsSync(join(root, 'web/dist/index.html'))) fail('装配后缺少 web/dist/index.html')
    if (!existsSync(join(root, 'web/nginx.conf.template')))
      fail('装配后缺少 web/nginx.conf.template')
    if (
      statSync(join(serverDir, 'lingshu-oa-server.jar')).size !== manifest.artifacts.serverJar.bytes
    ) {
      fail('装配后的服务端 jar 大小不符')
    }
  }

  console.log(
    `release artifacts verified：tag=${tag} version=${version} commit=${commit} run=${runId}/${runAttempt} ` +
      `server.jar sha256=${manifest.artifacts.serverJar.sha256} web-dist.tar.gz sha256=${manifest.artifacts.webDist.sha256}` +
      `${flags.assemble ? '（已装配到运行时镜像路径）' : ''}`,
  )
  return 0
}

main()
