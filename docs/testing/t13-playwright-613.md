# T13：Playwright 冒烟与真栈等待优化（#613 / #626）

本报告记录 #613 T13 的优化与实测证据：冒烟改用构建产物预览（`E2E_PREVIEW=1`）、并发可调（`PLAYWRIGHT_WORKERS`），真栈功能用例的登录改走真实后端登录接口 + 会话 cookie（`uiLoginByApiExpectWork`），并保留原有浏览器矩阵与顺序约束。

## 口径与基线

- 基线提交：`35bc6b4f`。CI run [52966174550](https://github.com/lautung/lingshu-oa/actions/runs/52966174550) 前端步骤：`Verify frontend` 150s、`Run Playwright smoke tests` 206s、`Build frontend` 10s；`npm ci` 5s。
- 基线真栈：CI run [52966174540](https://github.com/lautung/lingshu-oa/actions/runs/52966174540) `Run stack regression` 334s（含起栈/健康等待；功能套件约 236s）。
- 本机环境：Apple M1 Pro × 10 核 / 32 GB / macOS 26（darwin 27.3.0 arm64），Node v22.24.0、npm 10.9.9，Playwright 1.66.1；Chromium headless shell。
- 本地冒烟统一命令（在 `web/`）：`E2E_PREVIEW=1 PLAYWRIGHT_WORKERS=<N> npx playwright test --project=desktop-chromium --project=mobile-chromium --retries=0 --reporter=json`；运行前先 `npm run build:prod:vite`。`retries=0`，无额外重试掩盖波动。

## 冒烟：workers 2/3/4 与 dev server 对照

每个样本均 248 个用例（176 expected / 72 skipped，0 failed / 0 flaky）；跳过全部为视口/桌面专用条件（`shell.spec.ts`、`assign-roles.spec.ts`、`attendance-group.spec.ts`、`notice-admin.spec.ts` 等的 `test.skip` 文案：窄屏用抽屉、桌面配置页等），与基线用例清单一致。

| 模式 | workers | 真实墙钟 (s) | CPU user+sys (s) | 最大 RSS (MB) | 通过/跳过/失败/flaky |
|---|---|---|---|---|---|
| vite preview（`E2E_PREVIEW=1`） | 2 | 112.4 | 308.9 | 560.2 | 176 / 72 / 0 / 0 |
| vite preview（`E2E_PREVIEW=1`） | 3 | 86.3 | 341.2 | 468.8 | 176 / 72 / 0 / 0 |
| vite preview（`E2E_PREVIEW=1`） | 4 | 78.3 | 366.7 | 481.0 | 176 / 72 / 0 / 0 |
| vite dev server（默认，无 `E2E_PREVIEW`） | 3 | 115.6 | 500.0 | 779.0 | 176 / 72 / 0 / 0 |

- 预览模式相比 dev server 在同样 3 workers 下快 25%（86.3s vs 115.6s），CPU 消耗更低（341.2s vs 500.0s）；dev server 还需承担按需模块转换。
- workers 2→3 降 23%，3→4 再降 9%；4 workers 在 10 核机器上墙钟最短，但 CPU 与并发浏览器实例更高。CI 采用 `PLAYWRIGHT_WORKERS=3` 平衡墙钟与 2 核 runner 的 CPU/内存压力；本地默认不设 workers，由 Playwright 自适应。
- 重复运行（4 个样本）用例数、跳过原因、失败/flaky 完全一致，无状态泄漏；`fullyParallel: true` 与 mock 套件的隔离性未变。

### 冒烟按文件/浏览器耗时（preview workers=3，取各文件 duration 之和）

| 项目 | 文件 | 耗时 (s) | 用例数 |
|---|---|---|---|
| desktop-chromium | `template-edit.spec.ts` | 90.4 | 42 |
| mobile-chromium | `approval-start.spec.ts` | 17.1 | 8 |
| desktop-chromium | `approval-start.spec.ts` | 15.8 | 8 |
| desktop-chromium | `approval-detail.spec.ts` | 14.0 | 15 |
| mobile-chromium | `approval-detail.spec.ts` | 12.9 | 15 |
| mobile-chromium | `template-edit.spec.ts` | 9.2 | 42 |
| desktop-chromium | `assign-roles.spec.ts` | 9.2 | 4 |
| desktop-chromium | `shell.spec.ts` | 8.1 | 10 |

`template-edit.spec.ts`（桌面）是冒烟最重文件（42 用例、90s），其次为 `approval-start` / `approval-detail`；未通过删用例或降低断言提速。

## 真栈 e2e-stack

- 真实栈隔离环境（#613 T08）：`./scripts/test-round.sh fast`，Chromium 60 用例（`stack-webkit-mobile` 覆盖移动 WebKit 的 `p0-7-mobile-approval.spec.ts`）。
- 原有 60 个用例中 82 处 `uiLoginExpectWork` 表单登录 + 5 处显式 `uiLogin`；现将 79 处改为 `uiLoginByApiExpectWork`（真实 `/dev-api/admin/system/index/login` + 会话 cookie + 工作台/待处理落点断言），保留 3 处 `uiLoginExpectWork` 与 5 处 `uiLogin` 用于登录表单/落点/失败场景覆盖（由 `p0-1-auth`、`p1-9-workbench` 等断言）。
- `e2e-stack` 继续 `workers: 1`、`fullyParallel: false`，真实 API、共享数据与重置顺序未扩并发；`waitForTimeout` / `sleep` 在 `web/tests/e2e-stack` 为 0 处。
- 连续两次完整 `fast`（同一隔离栈复用卷）结果：第一次 API 46s + 功能 208s（60 passed）；第二次 API 34s + 功能 191s（60 passed）。两次均为 60/60，无状态泄漏；栈健康复用修复后 `ensure --build` 直接输出 `stack reused`（0.12s，不重建容器）。
- 真栈按文件耗时（第二次，Chromium）：`approval-designer.spec.ts` 35.2s（3 用例）、`p0-8-start-again.spec.ts` 18.6s、`p0-13-hr-main.spec.ts` 18.2s、`p0-15-kb-main.spec.ts` 14.3s、`p1-3-config-crud.spec.ts` 11.3s（4 用例）、`p0-14-expense-main.spec.ts` 10.2s；总计 60 用例 188.6s，套件墙钟 191s。

## 覆盖保留与回归

- 冒烟保留 `desktop-chromium`（1280×900）与 `mobile-chromium`（390×844）；兼容性矩阵保留 `desktop-webkit`、`mobile-webkit`、`desktop-1440-chromium`（`compatibility-pages.spec.ts` 关键页截图扫描，`#114/#117`），`compat-static` 仍独立运行。
- 未新增或删除断言/用例；跳过的 72 个仍由原 `test.skip` 视口条件产生；重复运行无 flaky。
- 风险：`template-edit.spec.ts` 桌面 90s 仍是冒烟关键路径，后续可再拆分慢用例但不在本票以减少断言换时间；CI 2 核 runner 上 workers=3 可能受 CPU 限制，实际 B11 分段以 CI 记录为准（见下）。

## CI 分段（B11 / B12）

after 分支 `8124a424` 的 5 次成功 CI 运行（1 次 PR ready + 4 次 `workflow_dispatch mode=full`）中位与冻结基线（5 次历史运行中位）对照：

| 指标 | 基线中位 (s) | after 中位 (s) | 变化 |
|---|---|---|---|
| Frontend job | 474 | 344 | −27.4% |
| verify frontend 步 | 179 | 130 | −27.4% |
| build frontend 步 | 14 | 3 | −78.6% |
| Playwright smoke 步 | 238 | 164 | −31.1% |
| Backend job | 631 | 547 | −13.3% |
| verify backend 步 | 616 | 526 | −14.6% |
| CI 墙钟 / Runner 累计 | 643 / 1054 | 557 / 885 | −13.4% / −16.0% |

- 冒烟实际 CI 分段（5 次中位）：verify 130s、build 3s、smoke 164s；`E2E_PREVIEW=1` + `PLAYWRIGHT_WORKERS=3` + `web:smoke` Nx 目标在 2 核 runner 上比基线 smoke 238s 降 31.1%，达到 T13 的冒烟提速目标；本机 preview workers=3 为 86.3s（workers 2/3/4 对比见上）。
- 真栈 B12（3 次 Regression 成功运行，`workflow_dispatch`）：Stack E2E 419s（stack regression 329s、Buildx 并行构建冷 134s→层复用 13–24s）、WebKit 386s、Chromium 236s；整套墙钟中位 420s（基线中位 399s，+5.3%；最新 dev 基线 592s，−28.9%）。功能套件每次 60/60 通过，WebKit 移动 smoke 保持。
- 失败/取消样本（不计入）：`53020302334`、`53020295178`（`f9bc95ea`，Linux 容器下 `local-scripts-selftest` 平台假设假红）、`53022108345`、`53022113281`（`469395b6`，Linux 僵尸进程判定假红）；修复 `8124a424` 后 5 个 CI 样本与 3 个 Regression 样本全部成功。
- 原始运行：CI [53023396369](https://github.com/lautung/lingshu-oa/actions/runs/53023396369)、[53023433122](https://github.com/lautung/lingshu-oa/actions/runs/53023433122)、[53025111423](https://github.com/lautung/lingshu-oa/actions/runs/53025111423)、[53026343943](https://github.com/lautung/lingshu-oa/actions/runs/53026343943)、[53027729155](https://github.com/lautung/lingshu-oa/actions/runs/53027729155)；Regression [53020306836](https://github.com/lautung/lingshu-oa/actions/runs/53020306836)、[53022117446](https://github.com/lautung/lingshu-oa/actions/runs/53022117446)、[53023490149](https://github.com/lautung/lingshu-oa/actions/runs/53023490149)。
