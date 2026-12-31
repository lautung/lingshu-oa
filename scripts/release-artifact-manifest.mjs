#!/usr/bin/env node
// 发布产物清单生成（#613 T17）：validate job 构建 jar 与 dist 后，生成带校验和/版本/提交/
// 运行来源的 manifest 与 web-dist 归档，供 publish job 校验后直接装配运行时镜像。
//
// 用法：node scripts/release-artifact-manifest.mjs --tag vX.Y.Z --commit <sha>
//        --run-id <id> --run-attempt <n> --artifact-dir <dir> [--root <repo>]
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  readFileSync,
  rmSync,
  statSync,
  writeFileSync,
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
      if (key === 'help') flags.help = true
      else flags[key] = argv[++index]
    }
  }
  return flags
}

function fail(message) {
  console.error(`release-artifact-manifest: ${message}`)
  process.exit(1)
}

function sha256File(path) {
  return createHash('sha256').update(readFileSync(path)).digest('hex')
}

export function parseTag(tag) {
  const match = /^v(\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?)$/.exec(tag ?? '')
  if (!match) fail(`标签 ${tag} 不是合法语义化版本（期望 vX.Y.Z 或 vX.Y.Z-预发布）`)
  return match[1]
}

function readVersions(root) {
  const pkg = JSON.parse(readFileSync(join(root, 'web/package.json'), 'utf8'))
  const pom = readFileSync(join(root, 'server/pom.xml'), 'utf8')
  const revision = /<revision>\s*([^<\s]+)\s*<\/revision>/.exec(pom)?.[1]
  return { webVersion: String(pkg.version ?? ''), pomRevision: revision ?? '' }
}

function main() {
  const flags = parseArgs(process.argv.slice(2))
  if (flags.help) {
    console.log(
      '用法：node scripts/release-artifact-manifest.mjs --tag vX.Y.Z --commit <sha> --run-id <id> --run-attempt <n> --artifact-dir <dir> [--root <repo>]',
    )
    return 0
  }
  const root = flags.root ? resolve(flags.root) : scriptRoot
  const tag = flags.tag
  const commit = flags.commit ?? ''
  const runId = flags['run-id'] ?? ''
  const runAttempt = flags['run-attempt'] ?? ''
  const artifactDir = flags['artifact-dir'] ? resolve(flags['artifact-dir']) : null
  if (!tag || !artifactDir) fail('缺少 --tag 或 --artifact-dir')
  if (!/^[0-9a-f]{40}$/i.test(commit)) fail(`提交 SHA 非法：${commit}`)
  if (!/^\d+$/.test(runId) || !/^\d+$/.test(runAttempt)) fail('run-id / run-attempt 必须是数字')
  const version = parseTag(tag)
  const { webVersion, pomRevision } = readVersions(root)
  if (webVersion !== version || pomRevision !== version) {
    fail(
      `版本不一致：tag=${version} web/package.json=${webVersion} server/pom.xml <revision>=${pomRevision}`,
    )
  }
  const serverJar = join(root, 'server/lingshu-oa-server/target/lingshu-oa-server.jar')
  const webDir = join(root, 'web')
  const distIndex = join(webDir, 'dist/index.html')
  const nginxTemplate = join(webDir, 'nginx.conf.template')
  if (!existsSync(serverJar) || !statSync(serverJar).isFile() || statSync(serverJar).size === 0) {
    fail(`缺少非空服务端 jar：${serverJar}`)
  }
  if (!existsSync(distIndex)) fail(`缺少前端构建产物：${distIndex}`)
  if (!existsSync(nginxTemplate)) fail(`缺少 nginx 模板：${nginxTemplate}`)

  rmSync(artifactDir, { recursive: true, force: true })
  mkdirSync(artifactDir, { recursive: true })
  const stagedJar = join(artifactDir, 'server.jar')
  copyFileSync(serverJar, stagedJar)
  const webTarball = join(artifactDir, 'web-dist.tar.gz')
  const tar = spawnSync('tar', ['-czf', webTarball, '-C', webDir, 'dist', 'nginx.conf.template'], {
    encoding: 'utf8',
  })
  if (tar.status !== 0) fail(`打包前端产物失败：${tar.stderr || tar.stdout}`)

  const manifest = {
    schemaVersion: 1,
    tag,
    version,
    commit: commit.toLowerCase(),
    runId,
    runAttempt,
    source: {
      workflow: 'Release',
      job: 'validate',
      event: process.env.GITHUB_EVENT_NAME || 'push',
      repository: process.env.GITHUB_REPOSITORY || 'lautung/lingshu-oa',
    },
    createdAt: new Date().toISOString(),
    artifacts: {
      serverJar: {
        file: 'server.jar',
        mediaType: 'application/java-archive',
        sha256: sha256File(stagedJar),
        bytes: statSync(stagedJar).size,
      },
      webDist: {
        file: 'web-dist.tar.gz',
        mediaType: 'application/gzip',
        sha256: sha256File(webTarball),
        bytes: statSync(webTarball).size,
      },
    },
  }
  writeFileSync(join(artifactDir, 'manifest.json'), `${JSON.stringify(manifest, null, 2)}\n`)
  console.log(
    `release artifacts staged：tag=${tag} version=${version} commit=${manifest.commit} run=${runId}/${runAttempt} ` +
      `server.jar=${manifest.artifacts.serverJar.bytes}B web-dist.tar.gz=${manifest.artifacts.webDist.bytes}B`,
  )
  return 0
}

process.exitCode = main()
