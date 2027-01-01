## Agent skills

Per-repo configuration for [Matt Pocock skills 1.3](https://github.com/mattpocock/skills/releases/tag/v1.3.1).

### 侦察

侦察复杂多域问题先派只读探索子代理（`research`）：一次一个事实域（DDL、客户端载荷、service 行为分开问），报告只要结论 + `file:line`；已定位的少量目标文件可直接读取。

### Coding standards

代码规范与审查判断准则集中在 `CODING_STANDARDS.md`（review 阶段必读；确定性规则由 `./scripts/verify.sh` 自动拦下）。

### Pull requests

创建或更新 PR（包括草稿 PR）前，必须读取并使用 Matt Pocock 的 `pr` skill（在当前可用 skills 中定位 `pr/SKILL.md`），按其模板编写 PR 正文。

PR 一律 `--draft` 创建：draft 期间的推送不触发 CI，本地 `./scripts/verify.sh` 绿且准备 review 才 `ready_for_review`（ADR 0070）。

报告 PR 链接直接抄 `gh pr create` 输出或 `gh pr view <n> --json url -q .url`，不要凭记忆手拼仓库名。

### 代码与安全评审

需要代码评审、安全审计、PR 评论处理或威胁建模时，先读 `docs/agents/review.md` 按场景路由对应 skill，避免同类 skill 重复触发。

### Commits

一个 ADR / issue 完成即提交，不把两轮改动留在同一工作区：收尾时 `git status` 只应剩一个主题的改动。混在一起后只能按 hunk 手工拆分，拆分本身会静默丢内容。

一律从 `dev` 切主题分支、PR 指向 `dev`（默认分支；`dev`/`main` 均受保护不可直推）。用户说「不用提 PR」时保护也不变：`dev`/`main` 仍不可直推（GH006）——切最短主题分支 → 最小 PR → `gh pr merge --auto --squash --delete-branch`，不要先试直推（`.githooks/pre-push` 也会在本地拦下）。`main` 是发布线，只接 `dev` 的发版 PR 与 `hotfix/*`，发版与 hotfix 回合流程见 `docs/development/release.md`（ADR 0083）。PR 正文写 `Closes #N`，合进 `dev` 即关闭 issue，避免后续会话按 open issue 重复认领。

长任务（多文件迁移、批量替换）按可独立验证的步骤分提交，每步一提交：中断后未提交的工作全部丢失，分步提交只丢最后一步。

### 等待长任务

CI 检查用 `gh pr checks <n> --required --watch --fail-fast`（`gh` 自带 watch，手写 `until` 轮询会把状态名写错并伪报完成）；本地 `verify.sh`、整套测试这类没有原生 watch 的任务用 `run_in_background` 起一次带超时的守卫（`timeout 1800 bash -c 'until 条件; do sleep 10; done'`），然后结束本轮等完成通知；同轮内不要用 `sleep N; tail` 前台轮询日志（前台 `sleep ≥ 5s` 会被 PreToolUse hook 拦下）。细节与判读方式见 `docs/agents/testing.md`「等待与判读」。

### 编排与集成

建 worktree 一律用 `./scripts/worktree-add.sh <branch> <path> [base]`：macOS 走 APFS clonefile 零拷贝准备 `web/node_modules`，Linux 走离线 `npm ci`。裸 `git worktree add` 建出来的目录缺 `web/node_modules`，首次提交会被 pre-commit 的 `verify:static` 拦下。主检出留给人工与其他会话；在主检出做写操作前先 `git symbolic-ref --short HEAD` 核对——多个会话共用一个主检出是常态，`git checkout` 是全局状态，不核对就会把提交落到别人的分支上。

盘点/清理分支用 `./scripts/branch-prune.sh`（默认 dry-run 只打印表，`--apply` 才删本地与远端分支及其 worktree；`main`/`dev`/`HEAD` 是硬编码白名单，当前检出分支与 worktree 也不会被删）。

### Issue tracker

Issues live in this repo's GitHub Issues (via the `gh` CLI). See `docs/agents/issue-tracker.md`.

### Triage labels

Canonical roles map 1:1 to tracker labels: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

从 `needs-triage` 直接实现一个 issue 时，先用 `file:line` 对着代码核验它的事实主张，再定方案——主张可能就是错的（#156 写「空列表返回 200」，实际早已是 201 失败）。

### Domain docs

Single-context: one `GLOSSARY.md` and `docs/adr/` at the repo root. 探索或修改产品业务代码（`server/`、`web/src/`）或命名领域概念前，先读 `docs/agents/domain.md`；纯 `scripts/`、`.github/`、`docs/agents/` 基建任务跳过。

### Module map

`docs/agents/client-modules.md` indexes the client modules and server approval ports with their interfaces; read it before grepping for a seam. `docs/agents/server-modules.md` maps the server modules (where `Result`/异常处理/安全过滤链/权限失效 live) and the request-rejection order of the security chain.

## 项目环境与运行

目标产品是**前端** `web/` 配合**后端** `server/`（具体版本见 `web/package.json` 与 `server/pom.xml`）。旧的 `管理端`/`员工端`/`其他` 前端不是目标产品。

- 工具链：Node 固定 `22.24.0`（`.nvmrc`；根 `npm ci` 装 Nx 工程依赖，`web/` 与 `server/` 依赖与锁文件独立，ADR 0106）。
- 统一入口：`make bootstrap`（首次初始化，未变化跳过）、`make check`（快速反馈）、`make verify`（完整提交门禁）、`make verify-fresh`（绕过 Nx 任务缓存）、`make dev` / `dev-server` / `dev-client`、`make test` / `smoke` / `build` / `clean` / `clean-cache` / `rebuild`、`make regression`（完整真栈回归）、`make release-build`（本地发布构建，不发布）；原生 `npm`/`mvn` 与 `VERIFY_NATIVE=1 ./scripts/verify.sh` 可独立执行，`make`/`verify.sh` 默认路径和 `check.mjs` 需要根 `node_modules/.bin/nx`（`npm ci`）。
- 本地启动（服务与端口、后端 jar、PostgreSQL/Redis、DB 初始化、种子账号、Compose 卷名坑）：`docs/development/local-dev.md`
- 命令与测试（前端 verify/e2e/api/build、仓库 verify、服务端测试、五类测试轮、覆盖率、安全套件、主栈回归）：`docs/agents/testing.md`
- Compose 演示栈：`docs/development/compose-demo.md`
- 生产部署（生产编排、必填变量、升级回滚）：`docs/deployment/production.md`
- 提交前门禁：`./scripts/verify.sh`（可配置 `git config core.hooksPath .githooks` 在提交前自动运行 `verify:static`；根与 `web/` 的 `node_modules` 必须已安装）。
