# #613 性能复测与最终报告（B01–B13）

本报告按 T01 冻结的基线（`docs/performance/bench-613-baseline.md` / `.json`，提交 `35bc6b4f`）复测全部 13 项场景，并汇总质量门禁、入口变化、遗留风险与回滚方式。

- 工具链：Node v22.24.0 / npm 10.9.9 / OpenJDK 21.0.12 / Maven 3.9.16；硬件 Apple M1 Pro × 10 核 / 32 GB / macOS darwin 27.3.0 arm64；时区 Asia/Singapore。
- 采样时间：基线 `2026-12-31T14:45Z–16:15Z`（Asia/Singapore 2026-12-31 22:45 至 2027-01-01 00:15，跨午夜）；after 本地复测 `2027-01-01` 00:30–02:22（Asia/Singapore）。
- 基线提交 `35bc6b4f`（dev）；after 为集成分支 `feat/nx-unified-engineering-613`：本地 B01–B13 运行提交 `485551fa`（后续两轴评审修复不改变本地复测场景）；CI 5 个样本运行于 `8124a424`；Regression 3 个样本运行于 `f9bc95ea` / `469395b6` / `8124a424`；最终文档提交 `73485c41`。

## 结论与目标对照

| 目标（Q45） | 基线 | after | 变化 | 结论 |
|---|---|---|---|---|
| 冷构建增幅 ≤10% | B01 248.1s / B02 55.5s | B01 244.1s / B02 57.9s | −1.6% / +4.3% | 达标（B01 更快；B02 增加来自根 `npm ci` 1.6s，仍在 10% 内） |
| 热启动降幅 ≥30% | B09 13.7s | B09 6.0s | −56.2% | 达标（jar 新鲜跳过 Maven，`java -jar` 就绪） |
| 无变更重复验证降幅 ≥70% | B03 276.2s | B03 4.5s | −98.4% | 达标（Nx 缓存 32/33 hit；warmup 后 3 次均 4.4–4.6s） |
| 单模块快速验证相对原完整验证 ≥50% | B04–B07 原完整 verify 715.6s | B04 94.9s / B05 11.6s / B06 347.0s / B07 430.3s | −86.7% / −98.4% / −51.5% / −39.9% | B04/B05（及 B06）达标；B07 范围扩大到跨端全量前后端，按 Q45 单列；见下方说明 |
| 本地完整验证降幅 ≥20% | B10 715.6s | B10 400.1s | −44.1% | 达标（after 覆盖 `server:verify`=mvn verify，范围比基线 `mvn test` 更宽，属保守口径） |
| 前端 CI 降幅 ≥20% | 474s（job） | 344s（job） | −27.4% | 达标（verify −27.4%、smoke −31.1%、build −78.6%） |
| 后端 CI 降幅 ≥15% | 631s（job） | 547s（job） | −13.3% | 未达标（差约 1.7 个百分点；见 CI 明细与瓶颈） |
| 纯前端 PR CI 降幅 ≥25% | 待 CI 表格 | 未切换（affected 观察模式） | — | 未达成：T15 观察阶段仍执行完整门禁，需积累无漏检证据后单独切换（见遗留风险） |
| 完整真栈回归降幅 ≥15% | 399s 墙钟 / 883s Runner | 420s 墙钟 / 1024s Runner | +5.3% / +16.0% | 未达标（相对最新 dev 基线 592s/1254s 为 −28.9%/−18.2%；T16 记录差距） |
| 发布构建降幅 ≥15% | B13 53.2s / B13-CI 155.5s | B13 41.6s；B13-CI 未重跑 | −21.8%（本地） | 本地 B13 达标；B13-CI 只接受语义化标签触发（会推送镜像与创建 Release），不在本票演练范围 |

范围差异说明：B04–B07 的基线没有范围选择，统一与 B10 的完整 verify 样本（715.6s，660.4–741.6s）比较；after 在基于 HEAD 的临时克隆中把 `dev` 指向 HEAD，只改一个样本文件，并设 `NX_SKIP_NX_CACHE=true` 强制真实执行（避免相同固定样本重复命中任务缓存，真实单次编辑是 cache miss）。B07 跨端变更把验证范围扩大到 web verify + 服务端全量测试（顺序执行），故降幅 39.9%，其剩余时间主要是未改动的服务端测试与尚未修复的 #632 慢测试；不能把它计作等范围加速。

## 本地场景明细

基线数据取自冻结 JSON（每场景本地 3 次成功样本；B04–B07 基线共用 B10 的全仓 verify 样本并单列范围差异）。after 每场景本地 3 次成功样本；B03 after 先 1 次 warmup 填充 Nx 缓存再测 3 次；B08/B09 after 使用本机 3306 MySQL 与 6389 Redis（`SPRING_DATA_REDIS_PORT=6389`）和已有开发数据卷；B10 after 运行 `verify-fresh`（`NX_SKIP_NX_CACHE=true ./scripts/verify.sh`）。

| 场景 | 基线中位 (s) | 基线极值 (s) | after 中位 (s) | after 极值 (s) | 变化 | 说明 |
|---|---|---|---|---|---|---|
| B01 无依赖缓存全量冷构建 | 248.1 | 227.7–268.2 | 244.1 | 223.7–252.8 | −1.6% | 3/3 成功；after 含根 `npm ci` 8.6s |
| B02 依赖命中全量构建 | 55.5 | 53.8–61.7 | 57.9 | 56.8–58.3 | +4.3% | 3/3 成功；根 `npm ci` 命中缓存 1.6s |
| B03 无变更重复验证与构建 | 276.2 | 267.9–307.2 | 4.5 | 4.4–4.6 | −98.4% | 4/4 含 warmup；缓存 32/33 hit |
| B04 单前端组件快速验证 | 715.6* | 660.4–741.6* | 94.9 | 93.6–106.6 | −86.7%* | *范围差异单列；web:verify（含 tooling checks） |
| B05 单后端模块快速验证 | 715.6* | 660.4–741.6* | 11.6 | 11.1–22.7 | −98.4%* | *范围差异单列；expense 模块 6 个测试类 |
| B06 后端公共模块快速验证 | 715.6* | 660.4–741.6* | 347.0 | 345.2–353.6 | −51.5%* | *范围差异单列；common → 服务端全量测试（2230 例） |
| B07 跨端契约改动验证 | 715.6* | 660.4–741.6* | 430.3 | 427.9–431.1 | −39.9%* | *范围差异单列；web verify（≈95s）+ 服务端全量测试 |
| B08 开发冷启动到后端服务就绪 | 47.0 | 46.7–55.8 | 39.3 | 39.1–39.5 | −16.4% | 3/3 成功；bootstrap 0.0s，clean 0.3s，dev-server 38.9s |
| B09 开发热启动到后端服务就绪 | 13.7 | 13.7–15.0 | 6.0 | 6.0–6.1 | −56.2% | 3/3 成功；jar 新鲜跳过 Maven |
| B10 本地完整验证 | 715.6 | 660.4–741.6 | 400.1 | 398.9–406.7 | −44.1% | `verify-fresh`，3/3 成功 |
| B13 发布构建（本地） | 53.2 | 52.6–71.3 | 41.6 | 40.4–44.4 | −21.8% | 3/3 成功；不推送镜像/不创建 Release |

阶段耗时（中位）：

- B01 after：clean-outputs 0.5s；root-ci-cold 8.6s；web-ci-cold 12.7s；server-install-cold 210.5s；web-build 11.7s（基线：clean 0.8；web-ci 12.7；server-install 217.0；web-build 25.8）。
- B02 after：clean-outputs 0.5s；root-ci-warm 1.6s；web-ci-warm 5.4s；server-install-warm 39.6s；web-build 10.4s（基线：clean 0.4；web-ci 6.3；server-install 38.2；web-build 10.4）。
- B03 after：nx-web-verify 4.1s；nx-web-build 0.5s（warmup 全量 1m28s，4/37 cache hit）。
- B04/B05/B06/B07 after：make-check 分别 94.9s / 11.6s / 347.0s / 430.3s。
- B08 after：bootstrap 0.0s；clean-outputs 0.3s；dev-server-ready 38.9s（基线 clean 0.3，dev-server-ready 46.6s）。
- B09 after：dev-server-ready 5.9s（基线 13.6s）。
- B10 after：verify-parallel 400.1s（web:verify 与 server:verify 并行；基线 verify 715.6s）。
- B13 after：clean-outputs 0.4s；release-build 41.2s（基线 clean 0.5；server-package 41.8；web-build 10.7）。

## CI 场景明细

### B11 PR / 推送 CI

基线（T01 冻结，5 次 CI 运行中位）：墙钟 643s、排队 6s、Runner 累计 1054s；Backend job 631s（verify 步 616s）；Frontend job 474s（verify 步 179s、build 步 14s、smoke 步 238s）。

after 共 5 次成功运行（1 次 PR ready + 4 次 `workflow_dispatch mode=full`，同一提交 `8124a424`）：

| Run | 事件 | 结论 | 墙钟 (s) | 排队 (s) | Runner (s) | Frontend job (s) | verify FE (s) | build FE (s) | smoke (s) | Backend job (s) | verify BE (s) |
|---|---|---|---|---|---|---|---|---|---|---|---|
| [53023396369](https://github.com/lautung/lingshu-oa/actions/runs/53023396369) | pull_request | success | 527 | 20 | 839 | 331 | 118 | 3 | 160 | 511 | 498 |
| [53023433122](https://github.com/lautung/lingshu-oa/actions/runs/53023433122) | workflow_dispatch | success | 691 | 13 | 1106 | 427 | 166 | 4 | 210 | 680 | 660 |
| [53025111423](https://github.com/lautung/lingshu-oa/actions/runs/53025111423) | workflow_dispatch | success | 499 | 2 | 885 | 408 | 160 | 5 | 201 | 470 | 444 |
| [53026343943](https://github.com/lautung/lingshu-oa/actions/runs/53026343943) | workflow_dispatch | success | 601 | 2 | 939 | 344 | 130 | 3 | 164 | 591 | 576 |
| [53027729155](https://github.com/lautung/lingshu-oa/actions/runs/53027729155) | workflow_dispatch | success | 557 | 2 | 861 | 310 | 114 | 3 | 145 | 547 | 526 |
| **中位** | — | — | **557** | **2** | **885** | **344** | **130** | **3** | **164** | **547** | **526** |
| **变化 vs 基线中位** | — | — | **−13.4%** | −66.7% | **−16.0%** | **−27.4%** | −27.4% | −78.6% | −31.1% | **−13.3%** | −14.6% |

- 前端 CI：job 中位 344s vs 474s（−27.4%），verify 130s vs 179s、build 3s vs 14s（单次 typecheck 复用）、smoke 164s vs 238s（preview + workers=3 + Nx 复用）→ **达到 ≥20% 目标**。
- 后端 CI：job 中位 547s vs 631s（−13.3%），verify 步 526s vs 616s（−14.6%）→ **未达到 ≥15% 目标**（差约 1–2 个百分点）；瓶颈：服务端测试仍含 #632 的约 70s 单请求回溯，且 2 核 runner 波动大（after verify 步 444–660s，基线 485–810s）。后续修复 #632 可再降约 70s（约 11%），或按需调整测试并行/分组（不得删断言）。
- 墙钟中位 557s vs 643s（−13.4%），Runner 累计 885s vs 1054s（−16.0%），排队 2s vs 6s。
- 失败/取消样本单列（不计入统计）：[53020302334](https://github.com/lautung/lingshu-oa/actions/runs/53020302334)、[53020295178](https://github.com/lautung/lingshu-oa/actions/runs/53020295178)（`f9bc95ea`，`check-local-scripts` 在 Linux 容器下的工作树/中断时序自测假设假红，已修）；[53022108345](https://github.com/lautung/lingshu-oa/actions/runs/53022108345)、[53022113281](https://github.com/lautung/lingshu-oa/actions/runs/53022113281)（`469395b6`，同一 Linux 僵尸进程判定假红，已修 `8124a424`）。两轮修复后的 5 个样本全部成功，无 flaky 重试。

### B12 真栈完整回归（Regression）

基线（T01 冻结，5 次 Regression 中位）：墙钟 399s、排队 6s、Runner 883s；Stack E2E 398s（build backend 16s + frontend 32s 串行、stack regression 296s）、WebKit 290s、Chromium 219s。最新 dev 基线 run [52966174540](https://github.com/lautung/lingshu-oa/actions/runs/52966174540) 墙钟 592s / Runner 1254s（串行构建 159s+32s，stack regression 334s）。

after 3 次成功运行（`workflow_dispatch`）：

| Run | 提交 | 结论 | 墙钟 (s) | 排队 (s) | Runner (s) | Stack E2E (s) | Buildx 并行构建 (s) | stack regression (s) | WebKit job (s) | Chromium job (s) |
|---|---|---|---|---|---|---|---|---|---|---|
| [53020306836](https://github.com/lautung/lingshu-oa/actions/runs/53020306836) | f9bc95ea | success | 526 | 4 | 1144 | 522 | 134（冷缓存） | 319 | 386 | 236 |
| [53022117446](https://github.com/lautung/lingshu-oa/actions/runs/53022117446) | 469395b6 | success | 420 | 3 | 969 | 419 | 24（层复用） | 338 | 323 | 227 |
| [53023490149](https://github.com/lautung/lingshu-oa/actions/runs/53023490149) | 8124a424 | success | 396 | 3 | 1024 | 390 | 13（层复用） | 329 | 390 | 244 |
| **中位** | — | — | **420** | **3** | **1024** | **419** | **24** | **329** | **386** | **236** |
| **变化 vs 基线中位 399s/883s** | — | — | **+5.3%** | — | **+16.0%** | +5.3% | — | — | — | — |
| **变化 vs 最新 dev 基线 592s/1254s** | — | — | **−28.9%** | — | **−18.2%** | — | — | — | — | — |

- **未达到 15% 降幅目标（按 T01 冻结中位）**：T16 已明确要求记录 B12 与目标差距。Buildx Bake 并行构建显著：冷缓存 134s vs 最新 dev 串行 191s（−30%），层复用后 13–24s；但整条 Regression 墙钟由 Stack E2E（390–522s，含 stack regression 319–338s）与两个兼容矩阵 job（236–390s，受 runner/缓存波动）主导，3 次 after 墙钟 396–526s、中位 420s 略高于冻结基线中位 399s；相对最新 dev 基线 592s 下降 28.9%。未达标原因：矩阵 job 未采用共享 dist（T16 评估净收益接近 0 保留独立构建）、stack e2e 的 API/功能仍占约 330s、GitHub hosted 2 核 runner 波动大；不建议通过缩矩阵/删用例达标。
- 真栈功能套件保持 `workers: 1`、WebKit 移动 smoke 与 1440 关键页覆盖不缩水；三次运行均 60/60 通过。
- 失败/取消样本：无（首轮 CI 失败不影响 Regression；本表 3 次均成功）。

### B13-CI 发布工作流

未重跑：`release.yml` 只由 `v*` 标签 push 触发，会真实推送 GHCR 镜像并创建 GitHub Release，不在本票演练范围。基线 2 次 Release 运行中位墙钟 155.5s / Runner 154s；T17 已通过本地真实产物 drill 与 `release-artifact-selftest`（14 用例）验证单次构建、manifest/校验和/来源验证、拒绝篡改/版本不符/符号链接，本地 B13 release-build 41.6s（−21.8% 达标）。下一个预发布标签时会自动获得 B13-CI after 实测。

## 质量门禁核验

- **测试与断言**：前端 161 个测试文件 / 2077 个用例全部通过（B03 warmup 日志，与基线 2077 一致）；服务端全 reactor 2230 个用例通过（17 个模块摘要合计，B06 日志；其中 server 模块 1214），基线同范围；B10 after 的 3 次 `verify-fresh` 全绿（400.1s 中位）。未删减用例/断言、未增加重试或超时；Playwright 跳过仍为基线同一组 72 个视口/桌面专用 `test.skip`。
- **覆盖率口径**：`web:verify-ci` 仍运行 `test:unit:coverage`，服务端 `server:verify` 仍运行 `mvn verify`（含 JaCoCo 聚合与 boot jar）；CI 断言报告非空；本地/CI 覆盖率：前端 Lines 86.8%、Branches 77.93%、Functions 78.92%、Statements 83.03%（CI frontend job log）；服务端 Lines 90.6%、Branches 73.0%（JaCoCo 聚合 CSV / coverage-summary）。
- **安全检查**：`.github/workflows/security.yml` 未改动（每周一 03:00 UTC + 手动，ZAP/安全套件完整保留）；静态安全守卫全部通过：`check:security-report` 26 断言、`check:zap-baseline` 12 断言、`check:v-html` 7 注入用例、`check:container` 13 注入用例（含 runtime Dockerfile 与源码 Dockerfile 加固/非 root/digest 一致）。
- **必需检查与分支保护**：`Backend tests and package`、`Frontend quality, smoke tests, and build` 名称与 draft/文档-only/fail-closed/手动枚举/固定 SHA/最小权限语义保持；`ci-workflow-selftest` 静态守卫通过。`REGRESSION`/`SECURITY`/`RELEASE` 职责与 ADR 0030/0070/0077/0083/0084/0085 保持。
- **缓存正确性**：`nx-cache-selftest` 13 用例、`nx-selftest` 5 用例通过；B03 实测 32/33 命中；CI 不上传/不恢复 Nx 缓存（不可信 PR 不污染发布）；`verify-fresh`/`make clean-cache`/`VERIFY_NATIVE=1` 回退均保留。
- **隔离**：`stack-selftest` 14 用例通过；真实隔离栈连续两次 `test-round.sh fast` 均 60/60 通过（功能 208s→191s，API 46s→34s）；`reset` 拒绝 dev 用途、错误项目、`STACK_EXTERNAL=1`，开发 Redis 标记 `t08:dev-marker` 保持；修复了 test-round 导出派生 `COMPOSE_PROJECT_NAME` 导致健康复用失效的问题（修复后 `ensure --build` 0.12s 复用）。
- **发布完整性**：`release-artifact-selftest` 14 用例（含本地真实产物 drill：manifest 生成+verify 装配成功、篡改副本拒绝、版本不符拒绝）；`release.yml` 静态断言 validate 只构建一次、publish 下载校验后仅运行时 Dockerfile 推送、权限/并发/Release 顺序正确；两个源码 Dockerfile 与 `docker build`/`docker compose build` 路径保持不变。归档校验同时拒绝符号链接/特殊类型条目。
- **原生回退**：`VERIFY_NATIVE=1 ./scripts/verify.sh` 保留原串行 npm/mvn 路径（`local-scripts-selftest` 21 用例；坏 Nx 路径有明确报错）；`npm`/`mvn`/`docker compose` 原生命令可独立执行；Make/Nx 入口依赖根 `node_modules`。
- **验证记录**：最终 `TZ=Asia/Shanghai ./scripts/verify.sh` 绿（EXIT=0），`verify-fresh` 三次通过；期间发现并修复既有年度日期缺陷 #633（`DemoMigrationContractTest` 1 月 1–4 日假红，改为按原始迁移契约断言入职日 = 当年 1 月 5 日），未改产品代码；#632（SensitiveDataMasker 回溯导致审批详情 70s）仍为独立产品缺陷，未在本票修改，其耗时仍计入服务端测试（B06/B07/B10/B11 未受益）。
- **Code review**：两轴评审完成并处理：修复 cookie origin 单一来源、tar 符号链接拒绝与自测注入、缓存白名单 ADR 同步、版本单一来源（去除 CI env 复制）、`ci-affected` `response.ok` bug、共享 Redis 测试 Bean 去重、冒烟复用 `web:smoke` Nx 目标、bake 注释/重复 group 清理、回滚措辞校正；其余 judgement call（多个脚本的 `parseArgs` 小规模重复、`release.yml` 内联版本校验）保留并作为后续重构建议；无未关闭阻塞发现

## 入口变更与维护成本

新增入口与文件：

- 根：`package.json` / `package-lock.json`（仅 nx@24.2.1 + 工程工具）、`.nvmrc`（22.24.0）、`nx.json`、`docker-bake.hcl`；五个 `project.json`（server/web/tooling/integration/perf）。
- Make（保持简短兼容入口）：新增 `bootstrap`、`check`、`verify-fresh`、`smoke`、`build`、`clean-cache`、`rebuild`、`regression`、`release-build`、`benchmark`、`benchmark-cold`；既有 `install` 转 bootstrap、`dev`/`dev-server` 转 `dev-server.mjs`、`clean` 转 `clean.mjs`，其余保留。
- 脚本：`bench.mjs`/`bench-scenarios.mjs`/`bench-selftest.mjs`、`check-node-version.mjs`、`nx-selftest.mjs`、`nx-cache-selftest.mjs`、`check.mjs`/`check-selftest.mjs`、`bootstrap.mjs`/`bootstrap-selftest.mjs`、`dev-server.mjs`、`clean.mjs`、`stack.mjs`/`stack-selftest.mjs`、`ci-run.mjs`、`ci-summary.mjs`、`ci-affected.mjs`/`ci-affected-selftest.mjs`、`ci-workflow-selftest.mjs`、`release-artifact-manifest.mjs`/`release-artifact-verify.mjs`/`release-artifact-selftest.mjs`、`local-scripts-selftest.mjs`；改造 `verify.sh`/`test-round.sh`/`worktree-add.sh`/`perf/ops/*`/`compose-baseline-check.sh`。
- 容器/CI：`server/lingshu-oa-server/Dockerfile.runtime`、`web/Dockerfile.runtime`；`ci.yml`/`regression.yml`/`release.yml` 均保留原生命令并增加 Nx 复用/Job Summary/枚举入口/Buildx Bake/产物 manifest 校验；`security.yml` 不变。
- 文档：ADR 0106–0109、`docs/testing/t13-playwright-613.md`、`docs/testing/condition-record-70s-diagnosis.md`、`docs/performance/bench-613-{baseline,after}.{md,json}`；更新 `docs/agents/testing.md`、`docs/development/{local-dev,release}.md`、`AGENTS.md`。

合并/消除的重复逻辑：前端重复类型检查收口为单个 `web:typecheck` 任务（`web:build` 复用，独立 `build:prod` 保留）；服务端 46 个测试文件改为共享 `InMemoryRedisConfig` / `AttachmentObjectStoreTestConfiguration` / `application-test.yml` 公共配置合并等价 Spring 上下文；Playwright e2e-stack 79 处表单登录改 API helper（保留 8 处 UI 登录覆盖），冒烟改用预览并复用 `web:smoke`；CI smoke 复用 Nx `web:smoke`、Actions 复用 Nx 任务与摘要；服务端共享构建配置不再逐类重复。

删除：确认没有无调用的安全删除入口后未删除旧入口；原生命令与 Make 兼容入口保留作回退（ADR 0106/0107/0109）。维护成本：根新增一份 npm 依赖与 `check:*` 离线自测约 1–2 分钟静态门禁（提交前/CI 跑）；由并行 verify、缓存与测试上下文合并抵消（B10 −44%）；Node/JDK 版本仍由 `.nvmrc`＋`web/package.json`＋workflow＋Dockerfile＋`check:test-tooling` 单一守卫。

## 遗留风险与后续建议

- **B07 范围差异**：跨端变更扩大到 web+server 顺序验证，降幅 39.9% 未到 50%（其目标为单模块快速验证 ≥50%）；若希望进一步缩短，可让 `check.mjs` 并行执行选中的 web/server 任务（当前 verify.sh 已并行），或先修 #632 以削减约 70s 服务端慢测试。
- **纯前端 PR CI ≥25% 未达成**：T15 目前是 affected 观察模式（只写 Job Summary，不缩必需检查），这是有意保守策略；需先用观察证据确认无漏检，再单独评审切换，切换前纯前端 PR 仍跑前后端全量门禁。
- **B13-CI 未复测**：`release.yml` 只在 `v*` 标签 push 触发且会真实推送 GHCR 镜像并创建 Release；本次只在本地复测 B13（−21.8%）并做发布产物完整性/selftest；下一个预发布标签时会自动获得 B13-CI after 实测。
- **#632 未修复**：`SensitiveDataMasker` 键值正则在大文本上 O(n²) 回溯仍让 `ConditionRecordContractTest` 单请求约 70s；本票按 T12 边界另开 issue，不通过删断言/超时掩盖；修后服务端测试、B06/B07/B10/B11 会进一步下降。
- **缓存与信任**：Nx 任务缓存只在本工作区，CI 不恢复；GHA 缓存 scope 按 server/web 划分，锁文件/POM 变化会失效；不可信 PR 不触发发布；需持续维护白名单自测与版本单一来源守卫。
- **维护成本**：根 `package.json`/`package-lock.json` 与 `web` 独立锁文件并存，首次检出需两次 `npm ci`；Nx 升级需同步 `nx.json`/`project.json`/ADR；新增静态检查需加入 tooling whitelist 与 ADR 0107；`check:*` 自测会增加静态门禁时间，但由缓存/并行的收益覆盖。
- **元旦日期窗口**：已修 #633 的合同测试年度假红（测试断言改按原始迁移契约）；`V144` 演示种子 1 月 1–4 日入职日仍为未来由 `DemoHrSeeder` 运行时重锚（#411 设计），不修改已执行迁移 checksum。

## 回滚方式

- 代码回退：Revert 本集成分支全部提交（或按票回退）；原生 `npm`/`mvn` 与 `VERIFY_NATIVE=1 ./scripts/verify.sh` 仍独立可用；默认 `./scripts/verify.sh` 与 Make/Nx 入口需要根 `node_modules/.bin/nx`（`npm ci`），删除根工程文件会使这些入口不可用，但 `web/` 与 `server/` 的原生锁文件与源码不受影响。
- CI 回退：`ci.yml`/`regression.yml`/`release.yml` 保留原生 npm/mvn/docker compose 命令；`VERIFY_NATIVE=1` 走原串行 verify；`release.yml` 回退为源码 Dockerfile + 重复构建只需恢复 `file:` 与删除校验步骤（ADR 0109），分支保护与必需检查名不变。
- 环境回退：栈隔离状态在 `.cache/stack/*.json`（gitignore），删除状态与 `COMPOSE_PROJECT_NAME` 覆盖即恢复默认 compose 项目；Nx 缓存可用 `make clean-cache` 单独清理；`make clean` 只清项目产物，不碰依赖/数据卷/其他 worktree。

## 原始证据

- 基线：`docs/performance/bench-613-baseline.md`、`docs/performance/bench-613-baseline.json`（冻结于提交 `179b63e1`，数据提交 `35bc6b4f`）。
- after：`docs/performance/bench-613-after.json`；本地样本完整日志在 `.bench/after/logs/`（本机，gitignore）；CI 运行链接见 CI 场景明细。
- 复现命令：`node scripts/bench.mjs run <B01..B13> --runs 3 --variant after --label after --out .bench`；CI 导入：`node scripts/bench.mjs import-ci --workflow CI|Regression|Release --run <id,...> --label after --out .bench`。
