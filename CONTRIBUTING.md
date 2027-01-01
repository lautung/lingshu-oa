# 贡献指南

感谢你愿意为**灵枢办公（Lingshu OA）**做出贡献。本文说明如何准备开发环境、如何提交改动，以及 PR 需要满足哪些门禁。

参与本项目即表示你同意遵守 [贡献者公约（Contributor Covenant v2.1）](CODE_OF_CONDUCT.md)。

## 环境准备

- 前端在 `web/`（Vue 3.5 + Vite 8 + Element Plus + Pinia），后端在 `server/`（多模块 Maven；Spring Boot 4.1、JDK 21、Flowable 8.0 Process）。
- 完整的服务与端口、后端启动、PostgreSQL/Redis、数据库初始化与种子账号说明见 [本地启动与数据库](docs/development/local-dev.md)。
- 演示栈的启动方式见 [Compose 演示说明](docs/development/compose-demo.md)。
- 动手前建议先读 [领域文档约定](docs/agents/domain.md)、[客户端模块地图](docs/agents/client-modules.md)与 [服务端模块地图](docs/agents/server-modules.md)，再读与改动相关的 ADR。

## 分支与提交

- 两条长期分支（[ADR 0083](docs/adr/0083-dev集成线与main发布线双分支.md)）：`dev` 是集成线（默认分支），`main` 是发布线，两者都受保护、不可直推。
- 从 `dev` 切出主题分支，命名形如 `feat/<主题>-<issue>` 或 `fix/<主题>-<issue>`，PR 指向 `dev`。
- `main` 只接两类 PR：`dev` → `main` 的发版 PR（**只用 merge commit**，不 squash/rebase）与从 `main` 切出的 `hotfix/<主题>-<issue>`。发版、打标签与 hotfix 回合 `dev` 的步骤见 [发版流程](docs/development/release.md)。
- **一个 ADR / issue 完成即提交**，不把两轮改动留在同一工作区；收尾时 `git status` 只应剩一个主题的改动。混在一起后只能按 hunk 手工拆分，拆分本身会静默丢内容。完整纪律见 [AGENTS.md](AGENTS.md#commits)。
- 提交信息用 `类型(范围): 摘要（#issue）`，类型取 `feat` / `fix` / `refactor` / `test` / `docs` / `chore` 等；摘要用简体中文，代码标识符保持英文。
- 不修改 git 历史，不在一个 PR 里夹带无关重构。

## 代码风格

- 前端：ESLint + Prettier + `vue-tsc`。命名、模块边界与组合式写法遵循 [代码审查标准](CODING_STANDARDS.md) 与 [客户端模块地图](docs/agents/client-modules.md) 的约定。
- 后端：遵循 Java 21 与 Spring Boot 约定；保持 15 个领域模块与 ArchUnit 分层约束，业务规则收拢在 module 内，controller 只做传输层适配。结构说明见 [服务端模块地图](docs/agents/server-modules.md)。
- 文档：简体中文叙述，代码、文件名、配置键与命令用英文。
- 提交前务必跑格式化与静态检查（见下节「门禁」），不要依赖 CI 兜底。

## 测试

- 前端单测与 e2e、接口、安全套件的命令见 [测试命令与分层](docs/agents/testing.md)。
- 服务端测试：`mvn -pl lingshu-oa-server -am test`（合同测试用 H2 + 内存 Redis，不需要本地 PostgreSQL/Redis）；真实 PostgreSQL 基线与集成合同见 `make db-verify` / `make db-integration`（Testcontainers，需要 Docker）。
- 五类测试（功能、接口、性能、安全、兼容性）的方案与结论在 `docs/testing/`，常态化拓扑见 [ADR 0030](docs/adr/0030-测试常态化按主干回归与周安全跑可复现子集.md)。

## 门禁

提交前必须让仓库门禁全绿：

```sh
./scripts/verify.sh
```

建议在本机克隆内开启受控的提交前静态门禁（提交前自动跑 `npm --prefix web run verify:static`）：

```sh
git config core.hooksPath .githooks
```

它会串行执行前端全套静态门禁（定义见 [web/package.json](web/package.json) 的 `verify:static`）+ Vitest 单测，以及服务端的 `mvn -pl lingshu-oa-server -am test`。

## PR 流程

1. **一律以 draft 创建 PR**（`gh pr create --draft`）。draft 期间的推送不触发 CI，本地门禁绿且准备 review 时再 `ready_for_review`。约定来源见 [PR 门禁 ADR 0070](docs/adr/0070-PR门禁按draft态触发且镜像构建归主栈回归.md) 与 [AGENTS.md](AGENTS.md#pull-requests)。
2. PR 正文使用 [PR 模板](.github/PULL_REQUEST_TEMPLATE.md) 的结构：`## Summary` / `## Evidence` / `## Merge Danger`。
3. `## Summary` 用最小视图说明改动（调用树、组件树、差异或 Mermaid），`## Evidence` 给出改动前后的真实输出或测试结果，`## Merge Danger` 说明是单向门还是双向门，以及爆炸半径。
4. 关联 issue：在正文顶部写 `Closes #<number>`。
5. 至少一位 CODEOWNER（[@lautung](https://github.com/lautung)）review 后再合并。

## Issue

- Bug 与需求请走结构化 Issue 表单；表单会带入 `needs-triage` 标签，维护者评估后再排期。
- 安全漏洞**不要**开公开 issue，请按 [安全策略](SECURITY.md) 私密上报。
- Issue 与 PR 一律通过 `gh` CLI 操作，约定见 [Issue tracker](docs/agents/issue-tracker.md) 与 [Triage 标签](docs/agents/triage-labels.md)。

## 许可

本项目以 [Apache License 2.0](LICENSE) 发布。提交贡献即表示你同意以同一协议授权你的贡献。
