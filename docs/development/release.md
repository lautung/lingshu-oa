# 发版流程

分支模型见 [ADR 0083](../adr/0083-dev集成线与main发布线双分支.md)：`dev` 是集成线（默认分支），`main` 是发布线。
两者都受保护（必须走 PR、禁止 force push 与删除），必须检查为 `Backend tests and package` 与
`Frontend quality, smoke tests, and build`。

## 日常开发

1. 从 `dev` 切主题分支：`./scripts/worktree-add.sh feat/<主题>-<issue> ../<目录>`（默认基线即 `dev`）。
2. `gh pr create --draft`（默认指向 `dev`），本地 `./scripts/verify.sh` 绿后 `ready_for_review`。
3. 不必盯 CI：`gh pr merge <n> --auto --squash --delete-branch`，必需检查通过后 GitHub 自动合并并删分支
   （`--auto` 需要仓库开启 `allow_auto_merge`）。要看进度用 `gh pr checks <n> --required --watch --fail-fast`，
   不要手写 `until` 轮询。
4. 合进 `dev` 后 push `dev` 触发 CI 与主栈回归（Regression），PR 正文的 `Closes #N` 此刻关闭 issue。

分支清理用 `./scripts/branch-prune.sh`：默认 dry-run 打印
`<branch>\t<merged|squash-landed|HAS-UNIQUE-CONTENT>\t<last commit>`，`--apply` 才删本地与远端分支
以及对应 worktree。`main`/`dev`/`HEAD` 是硬编码白名单，当前检出分支与 worktree 也不会被删；
`HAS-UNIQUE-CONTENT` 的分支只列出，交给人工决定是否开 PR 补回。

## 常规发版（minor）

版本按 semver：minor = 一批功能，patch = hotfix，major 留给不兼容变更。版本口径只有一个
（ADR 0085）：`web/package.json` 的 `version`、`server/pom.xml` 的 `<revision>` 与发布 tag 三者逐字相等。
模块 POM 一律引用 `${revision}`，抬版本只改这两处，改完由 `check:version` 与 `release.yml` 双向拦。

1. 确认 `dev` 最新一次 Regression 是绿的：`gh run list --workflow Regression --branch dev --limit 1`。
2. 在 `dev` 上抬版本：切 `chore/release-<X.Y.Z>`，**两处一起改**——
   `npm --prefix web version <X.Y.Z> --no-git-tag-version`（改 `web/package.json` 与 `package-lock.json`），
   以及 `server/pom.xml` 的 `<revision>X.Y.Z</revision>`。`./scripts/verify.sh` 里的
   `check:version` 会在两处不一致时直接红，不会等到打标签才发现。PR 合进 `dev`。
3. 发起发版 PR（`dev` → `main`）：`gh pr create --base main --head dev --title "release: v<X.Y.Z>"`，等必须检查绿。
4. **只用 merge commit 合并**：`gh pr merge <n> --merge`。squash/rebase 会在 `main` 上生成 `dev` 没有的提交，
   两条线从此分叉，下次发版 PR 会冲突或重复列出已发布提交。
5. 等 push `main` 的 CI 与 Regression 绿后打标签：

   ```sh
   git fetch origin main
   git tag -a v<X.Y.Z> origin/main -m "v<X.Y.Z>"
   git push origin v<X.Y.Z>
   ```

6. `release.yml` 依次校验「标签提交在 `main` 上」与「标签 = `web/package.json` 版本 = 父 POM `<revision>`」，
   三者任一不等即失败；`validate` job 只构建一次 jar + dist 并生成带校验和/版本/提交/运行来源的
   `release-artifacts` manifest（`scripts/release-artifact-manifest.mjs`）；`publish` job 在下发镜像前
   先运行 `scripts/release-artifact-verify.mjs --assemble` 校验并拒绝外部 PR、跨运行、缺失或篡改产物，
   再以 `Dockerfile.runtime` 直接装配同一轮已验证的 jar/dist 推送 `ghcr.io/lautung/lingshu-oa-server:<X.Y.Z>`、
   `ghcr.io/lautung/lingshu-oa-web:<X.Y.Z>`，最后建 GitHub Release（#613 T17、ADR 0109）。
   两个镜像都是 `linux/amd64` + `linux/arm64` 的 manifest list（ADR 0084）。源码构建路径
   （`docker compose build` / `docker build -f server/lingshu-oa-server/Dockerfile` / `web/Dockerfile`）
   保持不变，可独立排障或回退。部署侧用法见 [生产部署](../deployment/production.md)。

   镜像内 `META-INF/maven/com.lautung.lingshu/lingshu-oa-server/pom.properties` 的 `version`
   与 tag 一致（flatten 插件把 `${revision}` 拍平成具体版本），排查线上问题时不会再看到 SNAPSHOT。

   > 抬版本后本机 `~/.m2/repository/com/lautung/lingshu/` 会同时留着旧版本目录。跨版本切换构建时
   > 删掉整个目录，避免脱离 reactor 的构建拿到别的版本 jar（见 `docs/agents/testing.md`）。

发版后核一次架构（`manifest inspect` 只能证明条目存在，证明不了 arm64 镜像能启动）：

```sh
docker manifest inspect ghcr.io/lautung/lingshu-oa-server:<X.Y.Z> | grep -o '"architecture": *"[a-z0-9]*"'
```

应当看到 `amd64` 与 `arm64` 两条。要验证真的能跑，得在 arm64 宿主机上 `docker run` 一次——
GitHub 托管 runner 没有 arm64，这一步进不了 CI，发预发布标签时人工做。

## Hotfix（patch）

1. 从 `main` 切：`./scripts/worktree-add.sh hotfix/<主题>-<issue> ../<目录> origin/main`。
2. 修复并把 `web/package.json` 与 `server/pom.xml` 的 `<revision>` 一起抬到 `X.Y.(Z+1)`，
   `gh pr create --draft --base main`，绿后合并。
3. 按上面第 5 步在 `main` 上打 `vX.Y.(Z+1)`。
4. **立即回合 `dev`**：`gh pr create --base dev --head main --title "chore: 回合 hotfix vX.Y.(Z+1)"`，
   用 merge commit 合并。不要 cherry-pick：同一修复在两条线上变成两个提交，下次发版 PR 会冲突。

## 常见问题

- **发版 PR 列出了已发布的提交**：上一次 `dev` → `main` 或 `main` → `dev` 没用 merge commit。用一次
  `main` → `dev` 的 merge commit PR 把两条线重新接上。
- **`Check tag matches project versions` 失败**：三处版本有一处不一致。报错里带两侧值——
  `web/package.json` 与父 POM `<revision>` 必须与 tag 逐字相等（含 `-rc.1` 这类预发布后缀），
  不再只比主三元组。补一个抬版本的 PR（`dev` 上改、回合 `main`）后重打标签。
- **本地 `check:version` 红**：`web/package.json` 与 `server/pom.xml` 的 `<revision>` 不一致，
  或某个模块 POM 又被写回了字面版本。后者按报错 `file:line` 改回 `${revision}`。
- **`Check tag commit is on main` 失败**：标签打在了 `dev` 或主题分支上。删掉远端标签
  （`git push origin :refs/tags/v<X.Y.Z>`），在 `origin/main` 上重打。
- **`Release` 在 `publish` 阶段失败**（`docker/login-action` 登录 GHCR 失败、包名权限不足、镜像推送中断）：
  `validate` 已证明这条标签的源码可构建，失败点在推镜像或建 Release，没有半套镜像被当成发布——
  `release.yml` 特意把建 Release 放在两个镜像都推成功之后。修好原因（通常是 `packages: write` 权限或
  GHCR 包归属）后删掉远端标签重推同一版本即可，同一标签重跑会覆盖同名镜像：

  ```sh
  git push origin :refs/tags/v<X.Y.Z>
  git tag -a v<X.Y.Z> origin/main -m "v<X.Y.Z>"
  git push origin v<X.Y.Z>
  ```

  同一标签的 `Release` workflow 用 `concurrency: release-<ref>` 且 `cancel-in-progress: false`，
  上一次跑完才会开始下一次，不需要等它退出。
- **文档-only PR 的 backend/frontend 显示 skipped**：`ci.yml` 的 `changes` job 判定没有代码改动，
  跳过的 job 对必须检查等同通过，可以合并。
- **`gh pr merge --delete-branch` 输出 `failed to delete local branch … used by worktree`**：PR 已经合并
  成功，只是本地分支被某个 worktree 占着。先 `gh pr view <n> --json state,mergeCommit` 确认 `MERGED`
  并记下 sha，再 `git worktree remove --force <path>` 之后删本地分支。不要因为这条报错重跑合并。
- **`gh pr merge --delete-branch` 直接报 `fatal: 'dev' is already used by worktree at <主检出路径>`，
  且 `gh pr view <n> --json state` 仍是 `OPEN`**：与上一条不同，这次合并没有发生——`gh` 在合并**前**
  先试删本地分支，撞上主检出的 `dev` 就整体退出。改用不带删分支的合并，再手工清理：

  ```sh
  gh pr merge <n> --auto --squash          # 不带 --delete-branch
  git worktree remove --force <该 PR 的 worktree 路径>
  git branch -D <主题分支>
  git merge --ff-only origin/dev           # 主检出 fast-forward 到合并提交
  ```

  远端分支由 `delete_branch_on_merge` 自动删（2026-12-11 起），不需要再 `git push origin --delete`。

