#!/usr/bin/env node
// 发布产物复用离线自测与门禁（#613 T17）：
// - manifest 生成 + verify 成功路径与装配；
// - 拒绝篡改产物、大小不符、项目版本不符、提交不符、跨运行、外部 PR 事件、缺失/非预期条目、
//   归档路径穿越、符号链接/特殊类型条目；
// - release.yml 静态断言：validate 只构建一次并上传产物，publish 校验后仅用运行时 Dockerfile
//   装配推送，不重复 mvn/npm 构建，权限/并发/Release 顺序不变；运行时 Dockerfile 容器加固与源码路径一致。
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { gzipSync } from 'node:zlib'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const manifestScript = join(repoRoot, 'scripts', 'release-artifact-manifest.mjs')
const verifyScript = join(repoRoot, 'scripts', 'release-artifact-verify.mjs')
const COMMIT = 'a'.repeat(40)

let passed = 0
const failures = []

function test(name, fn) {
  try {
    fn()
    passed += 1
  } catch (error) {
    failures.push(`✗ ${name}：${error.message}`)
  }
}

function assert(condition, message) {
  if (!condition) throw new Error(message)
}

function writeFile(path, content) {
  mkdirSync(dirname(path), { recursive: true })
  writeFileSync(path, content)
}

function sha256Bytes(buffer) {
  return createHash('sha256').update(buffer).digest('hex')
}

function createFixture(version = '1.2.3') {
  const base = mkdtempSync(join(tmpdir(), 'release-artifact-selftest-'))
  const root = join(base, 'repo')
  writeFile(join(root, 'web/package.json'), `${JSON.stringify({ name: 'web', version })}\n`)
  writeFile(
    join(root, 'server/pom.xml'),
    `<project><properties><revision>${version}</revision></properties></project>\n`,
  )
  writeFile(join(root, 'server/lingshu-oa-server/target/lingshu-oa-server.jar'), 'jar-v1-bytes')
  writeFile(join(root, 'web/dist/index.html'), '<html>ok</html>')
  writeFile(join(root, 'web/nginx.conf.template'), 'server { listen 8080; }\n')
  return { base, root, artifactDir: join(base, 'artifacts') }
}

function runManifest(
  fixture,
  { tag = 'v1.2.3', commit = COMMIT, runId = '1234', runAttempt = '1' } = {},
) {
  return spawnSync(
    process.execPath,
    [
      manifestScript,
      '--root',
      fixture.root,
      '--artifact-dir',
      fixture.artifactDir,
      '--tag',
      tag,
      '--commit',
      commit,
      '--run-id',
      runId,
      '--run-attempt',
      runAttempt,
    ],
    { cwd: repoRoot, encoding: 'utf8', timeout: 20000 },
  )
}

function runVerify(
  fixture,
  {
    tag = 'v1.2.3',
    commit = COMMIT,
    runId = '1234',
    runAttempt = '1',
    event = 'push',
    assemble = false,
    artifactDir = fixture.artifactDir,
  } = {},
) {
  const args = [
    verifyScript,
    '--root',
    fixture.root,
    '--artifact-dir',
    artifactDir,
    '--tag',
    tag,
    '--commit',
    commit,
    '--run-id',
    runId,
    '--run-attempt',
    runAttempt,
    '--event',
    event,
  ]
  if (assemble) args.push('--assemble')
  return spawnSync(process.execPath, args, { cwd: repoRoot, encoding: 'utf8', timeout: 20000 })
}

function makeTarGz(entries) {
  const blocks = []
  for (const [name, content] of entries) {
    const data = Buffer.from(content, 'utf8')
    const header = Buffer.alloc(512, 0)
    header.write(name, 0, 100, 'utf8')
    header.write('0000644', 100, 8, 'ascii')
    header.write('0000000', 108, 8, 'ascii')
    header.write('0000000', 116, 8, 'ascii')
    header.write(`${data.length.toString(8).padStart(11, '0')} `, 124, 12, 'ascii')
    header.write(
      `${Math.floor(Date.now() / 1000)
        .toString(8)
        .padStart(11, '0')} `,
      136,
      12,
      'ascii',
    )
    header.write('        ', 148, 8, 'ascii')
    header.write('0', 156, 1, 'ascii')
    header.write('ustar\0', 257, 6, 'ascii')
    header.write('00', 263, 2, 'ascii')
    let sum = 0
    for (const byte of header) sum += byte
    header.write(`${sum.toString(8).padStart(6, '0')}\0 `, 148, 8, 'ascii')
    blocks.push(header)
    blocks.push(data)
    const padding = (512 - (data.length % 512)) % 512
    if (padding > 0) blocks.push(Buffer.alloc(padding, 0))
  }
  blocks.push(Buffer.alloc(1024, 0))
  return gzipSync(Buffer.concat(blocks))
}

function rewriteManifest(fixture, mutate) {
  const path = join(fixture.artifactDir, 'manifest.json')
  const manifest = JSON.parse(readFileSync(path, 'utf8'))
  mutate(manifest)
  writeFile(path, `${JSON.stringify(manifest, null, 2)}\n`)
}

// ---------------------------------------------------------------------------
// manifest + verify 行为
// ---------------------------------------------------------------------------

test('成功路径：manifest 生成 + verify + 装配', () => {
  const fixture = createFixture()
  try {
    const created = runManifest(fixture)
    assert(created.status === 0, `manifest 应成功：${created.stderr}`)
    const manifest = JSON.parse(readFileSync(join(fixture.artifactDir, 'manifest.json'), 'utf8'))
    assert(manifest.tag === 'v1.2.3' && manifest.version === '1.2.3', 'manifest 版本字段应正确')
    assert(manifest.commit === COMMIT, 'manifest 提交应正确')
    assert(manifest.runId === '1234' && manifest.runAttempt === '1', 'manifest 运行来源应正确')
    const verified = runVerify(fixture, { assemble: true })
    assert(verified.status === 0, `verify 应成功：${verified.stderr}`)
    assert(
      readFileSync(
        join(fixture.root, 'server/lingshu-oa-server/target/lingshu-oa-server.jar'),
        'utf8',
      ) === 'jar-v1-bytes',
      '装配后 jar 内容应一致',
    )
    assert(existsSync(join(fixture.root, 'web/dist/index.html')), '装配后应有 web/dist/index.html')
    assert(existsSync(join(fixture.root, 'web/nginx.conf.template')), '装配后应有 nginx 模板')
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝篡改产物（jar 校验和不符）', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    writeFile(join(fixture.artifactDir, 'server.jar'), 'tampered-jar')
    const res = runVerify(fixture)
    assert(res.status !== 0, '篡改 jar 应被拒绝')
    assert(
      res.stderr.includes('校验和不符') || res.stderr.includes('大小不符'),
      `应指出完整性失败：${res.stderr}`,
    )
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝篡改 manifest 大小', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    rewriteManifest(fixture, (manifest) => {
      manifest.artifacts.serverJar.bytes += 1
    })
    const res = runVerify(fixture)
    assert(res.status !== 0 && res.stderr.includes('大小不符'), `应拒绝大小不符：${res.stderr}`)
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝项目版本不符（tag 与 web/pom 版本分叉）', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    writeFile(join(fixture.root, 'web/package.json'), '{"version":"1.2.4"}\n')
    const res = runVerify(fixture)
    assert(
      res.status !== 0 && res.stderr.includes('项目版本与产物不一致'),
      `应拒绝版本不符：${res.stderr}`,
    )
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝标签/版本不一致（verify 标签被替换）', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    const res = runVerify(fixture, { tag: 'v9.9.9' })
    assert(res.status !== 0, '标签不符应被拒绝')
    assert(res.stderr.includes('标签不一致') || res.stderr.includes('版本不一致'), res.stderr)
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝提交 SHA 不一致', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    const res = runVerify(fixture, { commit: 'b'.repeat(40) })
    assert(res.status !== 0 && res.stderr.includes('提交不一致'), `应拒绝提交不符：${res.stderr}`)
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝跨运行/跨 attempt 产物', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    const crossRun = runVerify(fixture, { runId: '9999' })
    assert(
      crossRun.status !== 0 && crossRun.stderr.includes('运行来源不一致'),
      `应拒绝跨运行：${crossRun.stderr}`,
    )
    const crossAttempt = runVerify(fixture, { runAttempt: '2' })
    assert(
      crossAttempt.status !== 0 && crossAttempt.stderr.includes('运行来源不一致'),
      `应拒绝跨 attempt：${crossAttempt.stderr}`,
    )
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝外部 PR 事件', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    const res = runVerify(fixture, { event: 'pull_request' })
    assert(res.status !== 0 && res.stderr.includes('拒绝外部'), `应拒绝 PR 事件：${res.stderr}`)
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝缺失产物与非预期条目', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    rmSync(join(fixture.artifactDir, 'server.jar'))
    const missing = runVerify(fixture)
    assert(
      missing.status !== 0 && missing.stderr.includes('缺少发布产物'),
      `应拒绝缺失：${missing.stderr}`,
    )

    assert(runManifest(fixture).status === 0, 'manifest 应重建成功')
    writeFile(join(fixture.artifactDir, 'extra.txt'), 'unexpected')
    const extra = runVerify(fixture)
    assert(
      extra.status !== 0 && extra.stderr.includes('非预期条目'),
      `应拒绝多余文件：${extra.stderr}`,
    )
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝归档路径穿越且不装配', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    const evil = makeTarGz([['../evil.txt', 'bad']])
    writeFile(join(fixture.artifactDir, 'web-dist.tar.gz'), evil)
    rewriteManifest(fixture, (manifest) => {
      manifest.artifacts.webDist.sha256 = sha256Bytes(evil)
      manifest.artifacts.webDist.bytes = evil.length
    })
    rmSync(join(fixture.root, 'web/dist'), { recursive: true, force: true })
    const res = runVerify(fixture, { assemble: true })
    assert(res.status !== 0, '路径穿越归档应被拒绝')
    assert(res.stderr.includes('路径穿越'), `应指出路径穿越：${res.stderr}`)
    assert(!existsSync(join(fixture.root, 'web/dist/index.html')), '拒绝后不应装配')
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('拒绝归档符号链接/特殊类型条目且不装配', () => {
  const fixture = createFixture()
  try {
    assert(runManifest(fixture).status === 0, 'manifest 应成功')
    const staging = join(fixture.base, 'evil-tar')
    writeFile(join(staging, 'dist/index.html'), '<html>ok</html>')
    writeFile(join(staging, 'nginx.conf.template'), 'server { listen 8080; }\n')
    symlinkSync('../nginx.conf.template', join(staging, 'dist/link'))
    const archivePath = join(fixture.base, 'evil-web-dist.tar.gz')
    const tarResult = spawnSync(
      'tar',
      ['-czf', archivePath, '-C', staging, 'dist', 'nginx.conf.template'],
      { encoding: 'utf8', env: { ...process.env, COPYFILE_DISABLE: '1' } },
    )
    assert(tarResult.status === 0, `构造含符号链接的归档失败：${tarResult.stderr}`)
    const evil = readFileSync(archivePath)
    writeFile(join(fixture.artifactDir, 'web-dist.tar.gz'), evil)
    rewriteManifest(fixture, (manifest) => {
      manifest.artifacts.webDist.sha256 = sha256Bytes(evil)
      manifest.artifacts.webDist.bytes = evil.length
    })
    rmSync(join(fixture.root, 'web/dist'), { recursive: true, force: true })
    const res = runVerify(fixture, { assemble: true })
    assert(res.status !== 0, '含符号链接的归档应被拒绝')
    assert(
      res.stderr.includes('符号链接/特殊类型条目'),
      `应指出符号链接/特殊类型条目：${res.stderr}`,
    )
    assert(!existsSync(join(fixture.root, 'web/dist/index.html')), '拒绝后不应装配')
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

test('manifest 生成本身拒绝版本分叉与非法标签', () => {
  const fixture = createFixture()
  try {
    const badTag = runManifest(fixture, { tag: '1.2.3' })
    assert(
      badTag.status !== 0 && badTag.stderr.includes('语义化版本'),
      `应拒绝非 v 标签：${badTag.stderr}`,
    )
    const badVersion = runManifest(fixture, { tag: 'v1.2.4' })
    assert(
      badVersion.status !== 0 && badVersion.stderr.includes('版本不一致'),
      `应拒绝版本分叉：${badVersion.stderr}`,
    )
  } finally {
    rmSync(fixture.base, { recursive: true, force: true })
  }
})

// ---------------------------------------------------------------------------
// release.yml / Dockerfile 静态门禁
// ---------------------------------------------------------------------------

test('release.yml：validate 只构建一次并上传产物；publish 校验后仅装配推送', () => {
  const release = readFileSync(join(repoRoot, '.github/workflows/release.yml'), 'utf8')
  const validateStart = release.indexOf('  validate:')
  const publishStart = release.indexOf('  publish:')
  assert(validateStart >= 0 && publishStart > validateStart, '找不到 validate/publish job')
  const validateJob = release.slice(validateStart, publishStart)
  const publishJob = release.slice(publishStart)

  assert(validateJob.includes('Check tag commit is on main'), 'validate 应保留标签在 main 上的守卫')
  assert(
    validateJob.includes('Check tag matches project versions'),
    'validate 应保留版本一致性守卫',
  )
  assert(/mvn -B [^\n]*package/.test(validateJob), 'validate 应构建后端 jar')
  assert(validateJob.includes('npm run build:prod'), 'validate 应构建前端 dist')
  assert(validateJob.includes('release-artifact-manifest.mjs'), 'validate 应生成发布产物 manifest')
  assert(
    validateJob.includes('name: release-artifacts') && validateJob.includes('upload-artifact@'),
    'validate 应上传 release-artifacts',
  )
  assert(
    !validateJob.includes('docker/build-push-action') &&
      !validateJob.includes('docker/bake-action'),
    'validate 不应构建/推送镜像',
  )
  assert(!/permissions:\s*\n\s*contents:\s*write/.test(validateJob), 'validate job 不应有写权限')

  assert(/needs:\s*validate/.test(publishJob), 'publish 必须 needs: validate')
  assert(publishJob.includes('download-artifact@'), 'publish 应下载 validate 产物（同运行）')
  assert(publishJob.includes('name: release-artifacts'), 'publish 应下载 release-artifacts')
  assert(publishJob.includes('release-artifact-verify.mjs'), 'publish 应校验发布产物')
  assert(publishJob.includes('--assemble'), 'publish 应装配已校验产物')
  assert(
    publishJob.includes('server/lingshu-oa-server/Dockerfile.runtime'),
    'server 镜像应使用运行时 Dockerfile',
  )
  assert(
    publishJob.includes('Dockerfile.runtime') && publishJob.includes('file: web/'),
    'web 镜像应使用运行时 Dockerfile',
  )
  assert(!/mvn\s+-B/.test(publishJob), 'publish 不应重复 Maven 编译')
  assert(!/npm (ci|run build:prod)/.test(publishJob), 'publish 不应重复 npm ci / 前端构建')
  assert(
    publishJob.includes('packages: write') && publishJob.includes('contents: write'),
    'publish job 应只保留所需写权限',
  )
  const verifyIndex = publishJob.indexOf('release-artifact-verify.mjs')
  const loginIndex = publishJob.indexOf('docker/login-action')
  const firstBuildIndex = publishJob.indexOf('docker/build-push-action')
  const releaseIndex = publishJob.indexOf('Create GitHub Release')
  assert(verifyIndex >= 0 && loginIndex > verifyIndex, '应先校验产物再登录/推送镜像')
  assert(firstBuildIndex > loginIndex, '镜像构建应在登录之后')
  assert(releaseIndex > firstBuildIndex, 'Release 必须在镜像推送成功之后创建')
  assert(!/pull_request_target|issue_comment/.test(release), 'release.yml 不应使用特权触发器')
})

test('运行时 Dockerfile 与源码路径保持同样容器加固', () => {
  const sourceServer = readFileSync(join(repoRoot, 'server/lingshu-oa-server/Dockerfile'), 'utf8')
  const runtimeServer = readFileSync(
    join(repoRoot, 'server/lingshu-oa-server/Dockerfile.runtime'),
    'utf8',
  )
  const runtimeWeb = readFileSync(join(repoRoot, 'web/Dockerfile.runtime'), 'utf8')
  const sourceWeb = readFileSync(join(repoRoot, 'web/Dockerfile'), 'utf8')
  const serverDigest = /FROM eclipse-temurin:21-jre@(sha256:[0-9a-f]+)/.exec(sourceServer)?.[1]
  assert(serverDigest, '源码 Dockerfile 应保留 eclipse-temurin 21-jre 运行阶段')
  assert(
    runtimeServer.includes(`FROM eclipse-temurin:21-jre@${serverDigest}`),
    'server 运行时 Dockerfile 运行基础镜像应与源码路径一致',
  )
  assert(
    runtimeServer.includes('USER app') && !/USER root|USER 0/.test(runtimeServer),
    'server 运行时必须非 root',
  )
  assert(runtimeServer.includes('EXPOSE 8800'), 'server 运行时应暴露 8800')
  assert(runtimeServer.includes('HEALTHCHECK'), 'server 运行时应保留健康检查')
  assert(
    runtimeServer.includes('COPY --chown=app:app lingshu-oa-server/target/lingshu-oa-server.jar'),
    'server 运行时只装配已验证 jar',
  )
  const webDigest = /FROM (nginxinc\/nginx-unprivileged:[^@]+@sha256:[0-9a-f]+)/.exec(
    sourceWeb,
  )?.[1]
  assert(webDigest, '源码 web Dockerfile 应保留 nginx-unprivileged 运行阶段')
  assert(runtimeWeb.includes(`FROM ${webDigest}`), 'web 运行时基础镜像应与源码路径一致')
  assert(
    runtimeWeb.includes('USER 101') && !/USER root|USER 0/.test(runtimeWeb),
    'web 运行时必须非 root',
  )
  assert(runtimeWeb.includes('EXPOSE 8080'), 'web 运行时应暴露 8080')
  assert(runtimeWeb.includes('COPY dist/ /usr/share/nginx/html/'), 'web 运行时只装配已验证 dist')
  assert(
    runtimeWeb.includes('COPY nginx.conf.template /etc/nginx/templates/default.conf.template'),
    'web 运行时应保留 nginx 模板',
  )
  assert(
    sourceServer.includes('FROM --platform=$BUILDPLATFORM') &&
      sourceServer.includes('COPY --from=build'),
    '源码构建路径（多阶段 Dockerfile）应保留',
  )
})

if (failures.length > 0) {
  console.error('发布产物门禁失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`release artifacts self-test ok (${passed} cases)`)
