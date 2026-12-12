# 变更日志

本文件记录灵枢办公（Lingshu OA）的重要变更，格式参考 [Keep a Changelog 1.1.0](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [Unreleased]

### Changed

- 后端版本改走 CI-friendly versions（ADR 0085）：父 POM 的 `<revision>` 是唯一版本真值，
  19 个模块 POM 的 100 处与父 POM 自身 1 处共 101 处硬编码版本改为 `${revision}`，
  抬版本只改 `web/package.json` 与 `<revision>` 两处。`release.yml` 的版本检查从「只警告」
  改成 tag / 前端 / 后端三者严格相等，并新增 `check:version` 静态门禁（#431）。

## [1.0.1-rc.1] - 2026-12-12

预发布：验证多架构发布流水线，产物供 arm64 宿主拉取试用。

### Changed

- 发布镜像同时产出 `linux/amd64` 与 `linux/arm64` 的 manifest list（#430）：Apple Silicon 与 ARM
  云主机可以直接拉取。两个 Dockerfile 的构建阶段钉 `--platform=$BUILDPLATFORM`，编译不在 QEMU 里跑。
- `check:test-tooling` 新增多架构守卫：`release.yml` 的两处 `platforms` 必须逐字为
  `linux/amd64,linux/arm64`，两个 Dockerfile 的构建阶段必须钉 `$BUILDPLATFORM`，
  `release.yml` 必须有 `setup-qemu-action`。

## [1.0.0] - 2026-12-11

首次以「灵枢办公 / Lingshu OA」独立品牌发布的企业级协同办公与工作流平台基线。

### Added

- 根目录统一任务入口 `Makefile`：`install`、`dev`、`verify`、`test`、`coverage`、`up`、`down`、`logs`、`clean`
  与生产编排的 `prod-config`/`prod-up`/`prod-down`，每个目标自带 `help` 说明。
- 跨编辑器格式约定 `.editorconfig`：2 空格缩进、LF、UTF-8、末尾换行，Java/XML/SQL 放宽为 4 空格、
  Makefile 用 Tab、Markdown 保留行尾空格。
- 集中式环境变量模板 `.env.example`：与 `compose.yaml`、`compose.prod.yaml` 及后端
  `application*.yml` 实际读取的变量名逐一对齐，并标注哪些在生产编排中没有弱默认。
- 新增生产容器编排 `compose.prod.yaml`（项目名 `lingshu-oa-prod`）：只加载 `prod` profile、
  拉取 GHCR 版本化镜像、必填密钥缺失即快速失败、资源上限与预留、健康检查、日志轮转。
- 新增生产部署文档 `docs/deployment/production.md`：前置条件、环境变量清单、拉取与启动、
  升级与回滚、日志与健康检查、数据持久化要求、与演示栈的差异。
- 仓库根、`server/` 与 `web/` 各新增 `.dockerignore`，构建上下文排除 `target`、`node_modules`、
  `.git`、覆盖率与测试报告、性能产物与入仓证据。

### Changed

- 后端镜像先只复制父 POM 与 15 个模块 POM 并执行 `dependency:go-offline`，再复制源码打包：
  只改业务代码时依赖解析层命中构建缓存。
- 前端镜像的 `npm ci` 依赖层保持独立于源码，并补上 npm 缓存挂载。
- 演示栈 `compose.yaml` 的关键值全部可用环境变量覆盖（端口、镜像版本、库名口令、对象存储、
  日志轮转），并给每个长跑服务配置 json-file 日志轮转。
- `application-prod.yml` 补齐生产运行必需的装配项（mapper 定位、Jackson 时间格式、Flowable
  引擎表策略、对象存储无默认值），使 `prod` 成为可独立启动的 profile。

### Removed

- 演示栈不再独占写死宿主端口与库口令：宿主 3306 被占用时可只改 `.env`，无需改动编排文件。
