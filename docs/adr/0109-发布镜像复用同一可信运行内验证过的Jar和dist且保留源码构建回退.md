# 发布镜像复用同一可信运行内验证过的 Jar 和 dist 且保留源码构建回退

#613 T17 的发布产物复用决定。现状：`release.yml` 的 `validate` job 已构建 jar 与 dist，`publish` job 却从源码再编译一遍（mvn/npm 重跑），既慢又让镜像产物与已验证产物之间缺少可追溯的绑定。

## 决定

- **单次构建、清单绑定**：`validate` job 在标签提交通过「在 main 上」「tag = web/package.json 版本 = 父 POM `<revision>`」校验后，只构建一次 `mvn -B -f server/pom.xml -DskipTests package` 与 `npm ci && npm run build:prod`，由 `scripts/release-artifact-manifest.mjs` 生成 `release-artifacts/`（`server.jar`、由 `web/dist` + `nginx.conf.template` 打成的 `web-dist.tar.gz`、`manifest.json`）并上传 artifact。manifest 记录 schemaVersion、tag、version、commit SHA、runId、runAttempt、source（workflow=Release、job=validate）以及每个产物的文件名、字节数与 SHA-256。
- **发布前校验与拒绝条件**：`publish` job 仅从同一运行的 `release-artifacts`（`actions/download-artifact` 默认当前运行）取产物，并在登录 GHCR、构建/推送任何镜像之前运行 `scripts/release-artifact-verify.mjs --assemble`：拒绝非 `push` 事件（外部 PR/手动触发无权发布）、标签非语义化版本或与 manifest/`web/package.json`/POM revision 不一致、commit 与当前 `GITHUB_SHA` 不一致、runId/runAttempt 与当前运行不一致（跨运行/跨 attempt 产物）、缺失或非预期条目（含符号链接）、字节数或 SHA-256 不符（篡改）、以及 `web-dist.tar.gz` 含绝对路径或 `..` 的路径穿越条目。校验通过后把 jar 复制到 `server/lingshu-oa-server/target/lingshu-oa-server.jar`、把归档解到 `web/`（得到 `dist/` 与模板）。
- **镜像只装配已校验产物**：新增 `server/lingshu-oa-server/Dockerfile.runtime` 与 `web/Dockerfile.runtime`——单阶段运行时镜像，只 `COPY` 校验后的 jar / dist + nginx 模板；运行阶段基础镜像 digest、非 root 用户（`app` / `101`）、`EXPOSE` 与健康检查与源码 Dockerfile 保持一致。`publish` job 只执行 `docker/build-push-action`（运行时 Dockerfile，`linux/amd64,linux/arm64`，沿用 GHA 缓存 scope=server/web 与 metadata 标签），不再出现 `mvn` 或 `npm ci/build`。
- **权限、失败中止与发布顺序**：`validate` 仅 `contents: read`；只有 `publish` 有 `contents: write` + `packages: write`；`concurrency: release-${{ github.ref }}` 且 `cancel-in-progress: false` 防同时发布；校验失败或任一镜像构建/推送失败即中止，不会执行后面的 `Create GitHub Release`——Release 仍在两个镜像都推送成功之后创建，compose notes 的 digest 仍取 build-push-action 输出。
- **源码构建回退保留**：两个源码 Dockerfile（多阶段、构建阶段钉 `$BUILDPLATFORM`、依赖层 POM 拷贝）保持不变；README/部署文档中的源码构建路径（`docker compose build`、`docker build -f …/Dockerfile`）与 `mvn package`/`npm run build:prod` 独立可用，回退到从源码构建镜像不需要改工作流或 Dockerfile。
- **验证与演练**：`scripts/release-artifact-selftest.mjs`（`check:release-artifacts`）覆盖 manifest/verify 成功装配、jar 篡改、大小不符、项目版本分叉、标签不符、提交不符、跨运行/跨 attempt、外部 PR 事件、缺失/非预期条目、归档路径穿越不装配等 11 个行为用例，并静态核对 `release.yml` 的构建/权限/顺序与两个运行时 Dockerfile 的加固一致性。发布前演练：在本地对真实构建产物执行 manifest + verify 成功、篡改副本失败、版本不符失败（不推送镜像、不创建 Release）。
- **回退**：把 `release.yml` publish 的 `Verify and assemble release artifacts` 步骤与 download-artifact 删除，并将两个 `file:` 改回 `server/lingshu-oa-server/Dockerfile` / `web/Dockerfile`，同时删除 `Dockerfile.runtime` 与发布产物脚本即可回到从源码重复构建；分支保护、必需检查名与发布触发面不变。

Related: #613、T17；ADR 0070、0083、0084、0085、0106、0108。
