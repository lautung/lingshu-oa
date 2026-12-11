# dev 集成线与 main 发布线双分支

#421。仓库只有 `main` 一条长期分支，既是开发主线又是发布线；`release.yml`（#316）在推 `v*` 标签时构建并推 GHCR 镜像，但一直没打过标签——没有一条「什么时候算可发布」的线，发版节奏无从谈起。同时 `regression.yml` 只在 push `main` 跑，真栈问题要合进主干后才暴露，而主干就是唯一的线。

决定：

- **两条长期分支**：`dev` 是集成线，设为仓库默认分支（PR、Dependabot、`gh pr create` 默认指向它）；`main` 是发布线，只接 `dev` → `main` 的发版 PR 与从 `main` 切出的 `hotfix/*`。不设 `release/*`：单人维护，发版前的稳定期就是 `dev` 本身。
- **`dev` → `main` 与 `main` → `dev` 只用 merge commit**：squash/rebase 会在目标线上产生对方没有的提交，两条线历史分叉，下次发版 PR 冲突或重复列出已发布提交。主题分支 → `dev` 的合并方式不限。
- **hotfix**：从 `main` 切，合回 `main` 打 patch 标签后立即开 `main` → `dev` 的 merge commit PR 回合，不 cherry-pick。
- **版本**：semver，minor = 功能批次、patch = hotfix；首版 `v1.0.0`（`release.yml` 要求标签与 `web/package.json` 的 `version` 逐字相等，现值即 `1.0.0`）。按需发版，不定周期。
- **CI**：`ci.yml` push `dev` 与 `main` 都触发；`regression.yml` push `dev` 跑（集成期暴露）、push `main` 再跑一次作终验。
- **必须检查**：`dev` 与 `main` 同等保护（必须 PR、0 审批、管理员受约束、禁 force push 与删除），必须检查为 `Backend tests and package` 与 `Frontend quality, smoke tests, and build`。仓库已公开，ADR 0030 记录的「免费私有仓不可用 required checks」不再成立。
- **文档-only 跳过改到 job 内**：`ci.yml` 删掉 workflow 级 `paths-ignore`，新增 `changes` job 用 `dorny/paths-filter`（`predicate-quantifier: every`，`**` 减 `docs/**`、`**/*.md`）判定，backend/frontend `needs` 它并在无代码改动时被 `if` 跳过。workflow 不触发时必须检查永远「等待中」，PR 合不进去；job 被 `if` 跳过时 GitHub 记为通过。push 事件的 `base` 设为本分支，和推送前的提交比，而不是和默认分支 `dev` 比。
- **发版守卫**：`release.yml` 的 validate 首步校验标签提交是 `origin/main` 的祖先，否则失败，防止在 `dev` 或主题分支误打 `v*` 把未发布代码推进 GHCR。预发布标签同样只能打在 `main` 上。
- **issue 关闭时机**：默认分支是 `dev`，`Closes #N` 在合进 `dev` 时生效，即「做完就关」，不等发版。
- **工具默认值**：`scripts/worktree-add.sh` 的默认基线改为 `dev`。

考虑过的替代方案：

- **完整 git-flow（`release/*` + `hotfix/*`）**（否决）：单人项目里 release 分支只是多一次合并与回合，没有并行的发版稳定期需要隔离。
- **`dev` 作可随时重置的临时集成/预览分支，`main` 仍为主线**（否决）：解决不了「哪条线可发布」，还要处理 force push 后的本地分支漂移。
- **保留 `main` 为默认分支**（否决）：每次开 PR 都得记得 `--base dev`，人和代理都容易漏，漏一次就把未集成代码直接送上发布线。
- **占位 workflow 应对 paths-ignore**（否决）：GitHub 文档给的做法是建同名 job 的「永远成功」workflow 只在 docs 路径触发，同名对不上就静默失效，且两份触发条件要手工保持互补。
- **按 backend/frontend 路径分别跳过**（不做）：ADR 0070 已否决，理由不变；本条只沿用 ADR 0030 的文档-only 跳过语义。
- **不设必须检查、只靠约定**（否决）：0 审批 + 无必须检查时，红 CI 的 PR 照样能合，`main` 作为发布线没有任何硬门。

后果：

- 发版要多两步：在 `dev` 上抬 `web/package.json` 版本、开 `dev` → `main` PR。步骤见 `docs/development/release.md`。
- push `dev` 每次都跑主栈回归，Actions 分钟数约翻倍（发版时 push `main` 再跑一次）；换来的是集成期就看到真栈结果。
- 合并方式选错（squash 了发版 PR）会让两条线分叉；修复是补一次 `main` → `dev` 的 merge commit PR。仓库层面仍允许三种合并方式，因为主题分支 → `dev` 需要 squash。
- draft PR 上 `changes` 与两个门禁 job 都被跳过，GitHub 显示为通过，但 draft 本身不能合并，不构成绕过。
- 新建分支的首次 push 没有「推送前提交」，`paths-filter` 按全部文件判定，会跑满一轮门禁。

Related: #421、ADR 0030（测试常态化拓扑）、ADR 0070（draft 门禁）、ADR 0077（回归拆三 job）、`.github/workflows/ci.yml`、`.github/workflows/regression.yml`、`.github/workflows/release.yml`、`docs/development/release.md`、`CONTRIBUTING.md`。
