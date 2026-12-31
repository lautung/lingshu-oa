# CI 分层及门禁以完整门禁为默认且 affected 先观察再启用

#613 T14/T15 的 CI 分层与门禁决定。在 ADR 0106（Nx 工程边界）与 ADR 0107（缓存白名单/影响传播）之上，需要让 Actions 复用 Nx 任务、输出可核对的性能摘要，并保证在取得无漏检证据前不缩小 PR 门禁。

## 决定

- **四条工作流职责不变**：`ci.yml`（PR 与 push dev/main 的必需检查）、`regression.yml`（push dev/main 真栈与兼容矩阵）、`security.yml`（每周一 03:00 UTC 安全整轮与手动触发）、`release.yml`（语义化标签发布）；延续 ADR 0030、0070、0077、0083、0084、0085 的职责与纯文档 skip 语义。
- **必需检查名固定**：`Backend tests and package` 与 `Frontend quality, smoke tests, and build` 保持原名；不用 workflow 级 `paths-ignore`；draft PR 由 job 级 `if` 跳过（ADR 0070）；文档-only 由 `changes` job 判定；`changes` 失败或输出缺失 fail-closed 跑全量（#536）；规则仍由 `scripts/ci-workflow-selftest.mjs` 静态守卫。
- **并发与隔离**：`concurrency: ci-${{ github.ref }}` / `regression-${{ github.ref }}` 且 `cancel-in-progress: true`——同一 PR 或 dev 连推取消旧运行，不同 PR 的 ref 不同互不影响；`release-${{ github.ref }}` 为 `cancel-in-progress: false` 保护发布中镜像与 Release 不被打断；`security-regression` 固定组。
- **手动入口只接受枚举**：`ci.yml` 的 `workflow_dispatch.inputs.mode` 为 `choice`，枚举固定 `affected` / `full` / `fresh` / `regression` / `benchmark`，不接受任意命令或脚本输入；`run` 块禁止插值 `inputs.*`（只经 env 与枚举比较）。`full`/`fresh` 复用 `backend`/`frontend` 两 job（`fresh` 设置 `NX_SKIP_NX_CACHE=true`）；`manual-affected` 在 CI 运行 `scripts/check.mjs --base origin/dev`，`manual-regression` 运行 `./scripts/test-round.sh ci-stack`，`manual-benchmark` 运行 `scripts/bench.mjs run B10`。手动入口不替代受保护门禁。
- **Actions 复用 Nx 任务且保留原生回退**：backend/frontend 先 `npm ci` 根依赖，再用 `npx nx run server:verify`、`npx nx run web:verify-ci`、`npx nx run web:build`（复用同一 typecheck 任务结果 + 纯 vite 构建，ADR 0107/T10）；`web:verify-ci` 覆盖 verify-static 与覆盖率单测，`server:verify` 覆盖 `mvn -B -ntp verify`（测试 + 聚合覆盖率 + boot jar），门禁范围与原 CI 一致。原生命令（`npm run verify:ci`、`mvn verify`、release 的 `mvn package`/`npm run build:prod`）与源码构建路径保持可用作为回退。
- **缓存与信任边界**：`setup-node` 的 npm 缓存区分锁文件——backend 只用根 `package-lock.json`，frontend 合并根与 `web/package-lock.json`，regression/security 用 `web/package-lock.json`；Maven 缓存绑定 `server/pom.xml` 与 `server/**/pom.xml`；Playwright 浏览器缓存键取精确版本；ZAP 归档缓存键含版本与 SHA256；Buildx GHA 缓存 scope 分 `server`/`web`（regression/security/release）。Nx 任务缓存（`.nx/`）只在工作区本地，CI 不上传、不跨运行恢复，防止不可信 PR 注入任务结果；禁用 `pull_request_target`/`issue_comment`/`workflow_run` 特权触发；`ci.yml` 仅引用 `GITHUB_TOKEN`；所有 `uses:` 固定 40 位 SHA；顶层权限只读，仅 release 的 publish job 有 `packages: write` + `contents: write`；安全扫描每周期实际执行（ZAP 仅缓存工具归档）。
- **Job Summary（Q41）**：`scripts/ci-run.mjs` 包装关键阶段并写 `CI_METRICS_DIR/<stage>.json`；`scripts/ci-summary.mjs` 在 backend/frontend/手动 job 的 `if: always()` 步骤输出提交/运行链接、基准、affected 观察、阶段耗时与 Runner 累计（阶段合计）、缓存与工具版本、前后端覆盖率与失败阶段，失败也输出。
- **affected 观察（T15）**：`changes` job 以 `fetch-depth: 0` 运行 `scripts/ci-affected.mjs`——PR 取目标分支共同祖先；push 取上次同分支成功 CI 提交（GitHub API），不可达时回退 `event.before`；首次、历史不足、基准缺失、检测失败或无法分类一律回退全量。结果经 `needs.changes.outputs.affected` 进入 Job Summary，**不得进入任何 `if:` 条件**；观察阶段 backend/frontend 仍执行完整门禁，不缩减必需检查。切换为按 affected 缩范围必须先取得与全量对照的无漏检证据、保留可回滚开关并单独评审；证据不足时保持观察模式，不得宣称已完成切换。
- **回退方式**：删除 `workflow_dispatch`/手动 job/`ci-run`/`ci-affected`/`ci-summary` 接线并恢复 backend/frontend 的原生 npm/mvn 步骤即可；必需检查名与分支保护未变。

Related: #613、T14、T15；ADR 0030、0070、0077、0083、0084、0085、0106、0107。
