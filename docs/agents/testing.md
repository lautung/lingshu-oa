# Testing

测试怎么分层、挂载工具怎么用、服务端单元测试有哪些坑。命令见下节「命令」；覆盖率口径见 README「测试与覆盖率」。

五类测试（功能、接口、性能、安全、兼容性）的资产在 `docs/testing/`：`plan.md` 定测什么与怎么判，`plan/` 是用例与阈值，`report.md` 是结论与缺陷账本；逐轮原始证据只留 CI artifact 与本机 `docs/testing/evidence/`（已 gitignore）。性能资产见 `perf/README.md`（压测命令以它为准；造数必须在宿主机 `localhost` 执行，容器改写预签名 Host 会 403）。一键复跑用 `./scripts/test-round.sh all`，按类子命令见 `--help`。常态化拓扑见 ADR 0030：PR 维持轻量，push dev/main 跑栈回归（ADR 0083），每周跑安全，性能只在本地。

手工打栈的登录与调用范式见 `scripts/compose-demo-smoke.mjs`。可发起的模板只由 `/admin/process/findStartable` 回答：`oa_process_template.status = 1` 只是「已发布」，发布产物不可核验时仍不可发起。

## 命令

前端（都在 `web/` 下执行）：

- `npm run verify`：`verify:static` + 单测；`verify:static` 依次是 lint + typecheck + format:check + `check:docs`（模块地图、Markdown 相对链接、证据路径与体积）+ `check:legacy`（旧品牌词）+ `check:shell` + `check:v-html` + `check:tokens` + `check:contracts` + `check:test-tooling` + `check:env`（环境变量模板）+ `check:container`（容器降权，含离线自测）+ `check:self`（门禁自测）+ `check:security-report`（安全扫描报告转义自测）+ `check:zap-baseline`（ZAP 脚本自测）+ `check:test-round`（复跑脚本自测）+ `check:branch-prune`（分支盘点自测）+ `check:perf-ops`（性能运维脚本离线自测）+ `check:perf-mixed`（混合压测离线自测）+ `check:local-scripts`（Makefile / pre-commit 离线自测）+ `check:version`（版本口径检查）（提交前必跑；完整清单以 `web/package.json` 的 `verify:static` 为准）。纯 `scripts/`、`.github/`、`docs/` 改动中途核验可只跑 `npm --prefix web run verify:static`（分支盘点自测是其中最慢的一步，20 个沙箱用例约 55 秒：每个用例在临时仓库里造分支并跑真实 git 判据，成本随分支数线性增长），最终提交前再跑全仓 `./scripts/verify.sh`。`check:self` 的注入路径用 `BRANCH_PRUNE_SELFTEST_GUARDS_ONLY=1` 只跑白名单守卫，不重跑整套沙箱。
- `npm run verify:ci`：与 `verify` 同一条前置链，末位换成带覆盖率的单测（CI 用）；两条链的 parity 由 `check:test-tooling` 校验，不要只往一条加检查。
- `npm run test:e2e`：Playwright；默认自动启动 9530 dev server，设置 `E2E_BASE_URL` 指向已构建客户端时不再启动。模板级重构或改动路由/可交互 DOM 后，建议同步运行对应模块的 `--project=desktop-chromium --project=mobile-chromium`，尽早暴露真实浏览器严格模式定位与无障碍名称冲突。
- `npm run test:api`：接口套件（打已运行的 Compose 栈，见 `playwright.api.config.ts`）。**需要干净演示栈**：`globalSetup` 检测到压测造数会直接报错，先 `docker compose down --volumes --remove-orphans && docker compose up -d --build --wait`。改了服务端必须带 `--build`：直接 `up -d` 会沿用旧 jar，新用例红得莫名其妙、旧套件假绿。
- `npm run build:prod`：类型检查 + 生产构建。

仓库：

- 统一入口（#613，ADR 0106）：根目录用固定版本 Nx（`nx@24.2.1`）编排五个逻辑项目（server/web/tooling/integration/perf）的原生命令；根 `package.json` 的 `engines.node`、`.nvmrc`、`web/package.json` 与 CI 统一为 Node `22.24.0`，根目录 `npm ci` 安装工程依赖（`web/package.json` + `web/package-lock.json` 仍独立维护）。Make 保留熟悉目标并委托 Nx：
  - `make check`：快速反馈，按改动路径选择受影响项目/任务（`scripts/check.mjs`；基准缺失、浅历史、检测失败或无法分类时回退全量 `verify`）
  - `make verify`：完整提交门禁，由 Nx 并行调度 `web:verify` 与 `server:verify`（服务端 `mvn -B -ntp verify`，与 CI 同口径）。`NX_PARALLEL`（默认 3）与 `VERIFY_SERIAL=1` 控制跨项目并发上限；`VERIFY_FAIL_FAST=1` 任一任务失败即停（`--nxBail`），默认跑完汇总失败；`VERIFY_VERBOSE=1` 输出完整日志（默认 Nx `summary`：成功折叠、失败给出尾部与完整日志路径）；`VERIFY_NATIVE=1 ./scripts/verify.sh` 回退到无 Nx 的串行原生命令；`make verify-fresh` 绕过 Nx 任务缓存强制重跑（保留依赖下载缓存）
  - `make bootstrap`（`node scripts/bootstrap.mjs [--check]`）：首次初始化检查 Node、根/Web 依赖、Maven 与浏览器，未变化时跳过；`make dev-server` / `make dev` 已自动按需 bootstrap（跳过浏览器）并只在源码比 jar 新时增量 `package`
  - `make test` / `make smoke` / `make build` / `make clean` / `make clean-cache` / `make rebuild`
  - `make regression`：完整真栈回归（干净起栈 + 接口 + 功能 + 静态兼容矩阵，不跑性能/安全）
  - `make release-build`：本地生成 jar 与 dist，不推送镜像、不创建 Release
  - `make benchmark` / `make benchmark-cold`：性能基准计时（`node scripts/bench.mjs list` 查看 B01–B13）
  - 原生入口仍可独立使用（排障/回退）：`npm --prefix web run …`、`mvn -f server/pom.xml …`、`VERIFY_NATIVE=1 ./scripts/verify.sh`、`./scripts/test-round.sh …`；`make`/`verify.sh` 默认路径与 `scripts/check.mjs` 需要根 `node_modules/.bin/nx`（`npm ci`）。Nx 任务缓存默认关闭，仅白名单内的确定性任务（前端 lint/typecheck/format-check/test-unit/build 与 tooling 纯静态检查/离线自测）开启；Maven/Spring、浏览器、真栈、性能与发布任务永不复用结果（ADR 0107）。`make verify-fresh` 或 `--skip-nx-cache` 强制重跑；`make clean-cache` 只清本工作区 `.nx/cache`。新 worktree 用 `./scripts/worktree-add.sh` 创建，同时准备根与 web 依赖，`.nx/` 缓存与构建报告按工作树隔离。
- `./scripts/verify.sh`：默认经 Nx 并行跑 `web:verify` + `server:verify`（需要根 `node_modules/.bin/nx`，即先 `npm ci`；`VERIFY_NATIVE=1` 回退原串行原生命令 `npm --prefix web run verify` + `mvn -B -pl lingshu-oa-server -am test`）。安全扫描报告转义自测在 `verify:static` 的 `check:security-report` 里，本地与 CI 共用同一步。可运行 `git config core.hooksPath .githooks` 让 `pre-commit` 在每次提交前自动执行 `verify:static`（同时要求根与 `web/` 的 `node_modules` 已安装）。
- `./scripts/test-round.sh all`：五类测试一键复跑（按类子命令见 `--help`；方案与证据在 `docs/testing/`）。常态化拓扑见 ADR 0030：PR 轻量，push dev/main 跑栈回归（ADR 0083），每周跑安全，性能只在本地。
- `./scripts/test-round.sh fast`：日常快速真栈验证（起栈可复用 + 重置考勤测试数据 + 单轮接口 + 功能，约 3–5 分钟），日常改动用它，不必跑 `all`。`api` / `functional` phase 起跑前会清理测试产生的考勤请假/加班/打卡/发放流水与一次性测试账号，保留演示种子；考勤用例本身也按轮创建一次性用户（`tests/helpers/attendance-fixture.ts`），不消耗 alice 的当月空闲工作日。
- `./scripts/test-round.sh compat-static`：只跑静态兼容矩阵（`build:prod` + `vite preview`，不依赖后端/数据库）；`COMPAT_PROJECTS` 可只跑指定 project（CI 按 Chromium/WebKit 拆分）。
- 回归脚本的组合流程（`clean` / `ci-stack` / `all` / `fast`）整轮只构建一次镜像，后续 phase 复用；`SKIP_BUILD=1` 让脚本只 `up --no-build`（镜像由外部构建，如 CI 的 Buildx 阶段），`API_ROUNDS` 控制接口套件轮数（默认 2，CI 用 1）。
- 栈隔离与健康复用（#613 T08）：测试轮默认经 `scripts/stack.mjs` 使用按 worktree/用途隔离的栈（`lingshu-it-*` / `STACK_PURPOSE=regression` 的 `lingshu-reg-*`，独立端口段与子网，状态 `.cache/stack/<purpose>.json`），开发栈数据卷不会被清；`stack.mjs ensure` 在容器健康且 compose 配置哈希匹配时复用（`stack reused`），失健或配置变化才 `compose up --wait`，失败/超时打印容器状态与日志尾部；`stack.mjs health [--origin]` 以 `/dev-api/actuator/health` UP + 首页 200 为就绪口径（带超时与诊断）；`STACK_EXTERNAL=1` 指向已有外部服务且不可被重置；`make regression` 以 `STACK_PURPOSE=regression` 运行。

服务端（`server/`）：

- 共享测试配置（#613 T11）：纯 Redis 替身用 `com.lautung.lingshu.oa.support.InMemoryRedisConfig`（`@Import` 引入，不要在测试类里各写一份内部类），附件 + Redis 用 `AttachmentObjectStoreTestConfiguration`；`lingshu.oa.process-definition-dir=target/test-process-definitions` 已放进 `application-test.yml`，新用例不要重复 `@TestPropertySource`。相同上下文注解的测试类会复用同一个 Spring 上下文（全量套件上下文启动从 116 次降到 92 次）；带自定义 `@SpringBootTest(properties = ...)` 数据库 URL 或专属内部配置的类仍独立。
- `mvn -pl lingshu-oa-server -am test`：合同测试用 H2 + 内存 Redis，不需要本地 PostgreSQL/Redis；纯单测随域模块，`@SpringBootTest` 集中在 `lingshu-oa-server`，`-am` 会带上全部上游模块的测试（全量等价于父目录 `mvn test`）。
- `make db-verify`（等价 `npx nx run server:db-verify`；原生：`mvn -B -ntp -pl lingshu-oa-server -am test -Dtest=PostgresBaselineDbVerification -Dsurefire.failIfNoSpecifiedTests=false`）：真实数据库迁移验证（#639 T01 / #646 canonical PG），需要 Docker。Testcontainers 起带 pgvector 的 PostgreSQL 空库执行 `classpath:db/migration` 的 V1 基线 + V2–V4 后续迁移并校验 65 张业务表集合、基础种子、幂等、identity 序列、生成列、演示迁移与 `vector`/`pg_trgm`/`pg_stat_statements` 扩展，不触碰本地库/卷；Nx 目标显式 `cache: false`，结果不缓存。测试类名刻意不以 `Test` 结尾，常规 `mvn test` / `make verify` 仍只跑 H2 合同测试。
- `make db-integration`（等价 `npx nx run server:db-integration`；原生：`mvn -B -ntp -pl lingshu-oa-server -am test -Dtest='Postgres*DbIntegration' -Dsurefire.failIfNoSpecifiedTests=false`）：真实 PostgreSQL HTTP 合同与并发写入验证（#639 T02），需要 Docker。复用 `PostgresTestDatabase` 单例容器；每个测试类用 `@PostgresDbIntegrationTest`（`@ActiveProfiles("test")`）+ 自己的 `@DynamicPropertySource` 调用 `PostgresDbIntegrationSupport.registerDatabase` 建独立空库，Spring Boot 启动时应用 `classpath:db/migration` 基线（演示路径可传 `classpath:db/demo-migration`）。测试类命名约定 `Postgres*DbIntegration`（不以 `Test` 结尾，常规 `mvn test` 仍只跑 H2）；新集成类按此命名即自动纳入套件，结果不缓存。附件域合同（`PostgresAttachmentDbIntegration`）还会按随机端口启动真实 MinIO 容器（镜像 `bitnamilegacy/minio:2025.7.23-debian-12-r5@sha256:6dabb4a2088c9a79908de3bc05f4586c23ad2182c8908e7e3acbf61c1467fb20`，与 `compose.yaml` 同源；本地无镜像时需可拉取），验证预签名直传、授权下载、解绑清理与回滚补偿。
- `make kb-integration`（等价 `npx nx run server:kb-integration`；原生：`mvn -B -ntp -pl lingshu-oa-server -am test -Dtest='PostgresKb*DbIntegration' -Dsurefire.failIfNoSpecifiedTests=false`）：知识库真实 PostgreSQL 定向回路（#640 T11 / #651，ADR 0112），需要 Docker。覆盖中文分词全文检索（tsvector + pg_trgm 兜底）、草稿/归档/历史/单篇分享与跨空间权限零泄露、更新/删除/撤回/调岗即时隔离、Outbox 幂等/旧任务作废/手动重建；Nx 目标 `cache:false`，结果不缓存。
- `make kb-reindex`（等价 `npx nx run server:kb-reindex` → `node scripts/kb-reindex.mjs`）：对运行中的演示栈登录 → `POST /admin/kb/admin/reindex` 入队整文档重建 → 轮询 `GET /admin/kb/admin/reindex/status` 至无在途任务（有 `failed` 或超时非零退出）；真实任务不缓存（Nx 目标 `cache:false`）。测试用的 `kb:reindex` 按钮点由 V6 迁移种子授予 `super_admin`。
- **H2 合同测试的历史 schema 来源（#646）**：生产 Flyway 只有 PostgreSQL canonical 迁移 `classpath:db/migration`（V1 基线）与 demo `classpath:db/demo-migration`；H2 合同测试通过 `application-test.yml` 的 `spring.flyway.locations: classpath:db/h2migration` 加载 test-only 的旧 MySQL 历史迁移快照（`src/test/resources/db/h2migration`、`db/h2demomigration`、`db/seed` 与 `src/test/java/db/h2migration`，Java 包 `db.h2migration`），不随生产 classpath 发布。真实 PostgreSQL 集成测试是目标，后续逐步替代 H2 模拟；新增迁移只写 PostgreSQL 方言（V2+ / 演示 V100+），不要再往 `h2migration` 添加版本。旧材料说明见 `server/sql/archive-mysql/README.md`。
- 改过 `src/test/resources` 后先 `mvn clean test`：Maven 不会清理 `target/test-classes` 里已删除的资源，旧配置会继续生效。
- 单次运行会刷出数十 KB 结构化日志：重定向到文件后 `grep "Tests run:"` 看汇总；不要加 `-q`（会吞掉 surefire 汇总）。
- **服务端测试跟随进程时区**：CI runner 是 UTC，生产容器钉 `Asia/Shanghai`（+08:00，与 ADR 0031 同源）。本机时区不是 +08:00 时，复跑全量用 `TZ=Asia/Shanghai ./scripts/verify.sh`；测试里的「过去/未来」写成同日固定时刻（如 `LocalDate.now().minusDays(1).atTime(12, 0)`），不要用 `LocalDateTime.now().minusHours(N)`——凌晨窗口会跨日，先命中另一条校验（#544）。`check:test-tooling` 扫描 `server/**/src/test` 的 `LocalDateTime.now()` / `LocalTime.now()`，只白名单 `TestAuthTokens.java` 的会话登录时刻。

## 验证分层

- **实现期只跑受影响模块**：纯服务端改动跑 `mvn -pl lingshu-oa-server -am test -Dtest=<类名> -Dsurefire.failIfNoSpecifiedTests=false`；改了客户端再加 `npm --prefix web run verify:static`。不要在每个中间步骤跑全仓 `./scripts/verify.sh`。
- **全量只在集成分支收尾跑一次**：多票并行时每票各自跑一次全量会重复付出前端 1400+ / 后端 700+ 用例的墙钟成本（#461 八票每票 4–5 分钟）；实现者只跑定向测试，所有票合并与 code-review 修复完成后再在集成分支 tip 跑 `./scripts/verify.sh`，绿了才转 ready / 合并（见 `AGENTS.md` 的 PR 门禁）。
- **构建输出重定向后再取汇总**：`mvn ... > /tmp/test.log 2>&1` 后只 `grep "Tests run:"`；不要把整段构建/测试日志读回上下文。
- **格式化会重写文件**：`npm --prefix web run format`（prettier --write）批量重写后，之前 Read 过的文件会被编辑工具以 `File has been modified since read` 拒绝 Edit；批量格式化后重新 Read 再 Edit，或把格式化放到编辑完成之后（#613 因此多出 6 次失败 Edit）。

## 分层

- module 测试是主：phase、迟到归属、写后策略等规则打在 interface 上。
- view 挂载测试只覆盖模板状态分支与命令式接线，状态由 seam mock 驱动；不靠 view 测试重新断言 module 内部规则。理由见 `docs/agents/client-modules.md` 的约定。

## 客户端

- 共享工具 `tests/unit/support/harness.js`：`setupSession()`（pinia + 假 recognition）、`fakeRecognition()`、`installHttp(responder)`、`mountOptions(pinia, router)`、`elementStubs`。
- 全局 setup `tests/unit/setup.js` 由 `test.setupFiles` 加载：已注册 auto-unmount 与 nprogress stub，**不要**在单个 spec 里再写 `enableAutoUnmount`。
- 挂载 view 的常规流程：`setupSession()` → `createTestRouter([...])` → `router.push(...)` + `isReady()` → `mount(View, mountOptions(pinia, router))`。
- HTTP 用 axios adapter：`installHttp((config) => ok(data) / paged(records))`，每个 spec 的 `afterEach` 里 `http.restore()`。错误响应也归它：responder 抛 AxiosError 原样冒泡、抛其他错误包装成 `ERR_NETWORK`——#145/#155 的错误形状一处拥有（`renewal.spec` 是现成用例）。
- mock 调用次数断言用 `toHaveBeenCalledTimes`：`toHaveLength` 查的是函数形参个数（`vi.fn((config) => …)` 的 `length` 恒为 1），在 mock 上会静默错断；数组长度仍用 `toHaveLength`。
- 需要真实 Element Plus 渲染 `el-table`/`el-dialog` 插槽时：`vi.mock('element-plus', importOriginal)` 只替换 `ElMessage`/`ElMessageBox`，挂载时加 `plugins: [pinia, router, ElementPlus]` 与 `ensureDomApis()`。纯 stub 渲染不到 scoped slot，模板分支不会执行。
- Element Plus 必须留在 `vite.config.js` 的 `test.server.deps.inline`：外置时其内部 import 的 async-validator 与测试侧形成两份实例，`el-form.validate()` 静默失真（空必填判 VALID、错误不上屏），生产 rollup 单实例无此问题。删掉 inline 会让依赖校验的视图测试变红，所以配置由套件自守；排障前先看 ADR 0038，别重查一遍。
- EP 错误上屏走 100ms `refDebounced`：断言 `.el-form-item__error` 前用 `vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })` 开假时钟（只假 `setTimeout`，`flushPromises` 的 setImmediate 保留），`await vi.advanceTimersByTimeAsync(150)` 后再 `flushPromises()`；不要用真实 `setTimeout` 固定 sleep。
- 状态机 view（编辑器、分配角色、详情、发起页）优先 mock 模块接缝（`vi.mock('@/config/template-editor', ...)`），用 `reactive` state + spy 驱动各 phase，不启动真实模块。
- mock 工厂里不要引用顶层 `const`（TDZ）：先 `vi.hoisted(() => ({ holder: {} }))`，再在 `beforeEach` 里给 `holder.x` 赋值。

## e2e

- 默认 `npm run test:e2e` 起 9530 的 Vite dev server；设置 `E2E_BASE_URL` 时指向已构建客户端并跳过 dev server（兼容性矩阵，见 `docs/testing/plan/compatibility-matrix.md`）。
- 验证未提交的本地改动时，Compose 客户端占着 9530，dev server 的 `strictPort` 起不来：先 `docker compose stop client`，跑完 `docker compose start client` 恢复；跑栈上的已构建产物才走 `E2E_BASE_URL`。
- mock e2e 套件种会话 cookie 一律用 `tests/e2e/helpers/base-url.ts` 的 `e2eCookieURL()`（它是 `E2E_BASE_URL` 的唯一解读者）；真栈 e2e-stack 以 `tests/e2e-stack/helpers/origin.ts` 的 `stackOrigin()`（读 `DEMO_ORIGIN`）为唯一来源解读者，config/spec/helper 不重复拼来源。硬编码 `domain` 会让 `localhost` 与 `127.0.0.1` 两种入口表现不一致，失败点还会落在与该用例无关的断言上。
- **测试侧的「今天」只走 `tests/helpers/business-date.ts`（#406）**：`businessToday()` / `businessDayText(offset)` / `businessMonth()` 按业务时区 `Asia/Shanghai` 计算，与服务端容器 `TZ`、DB 会话时区、ADR 0031 同源。不要用 `new Date()` 配 `getFullYear/getMonth/getDate`（跟随 CI runner 的 UTC，业务日 00:00–08:00 与服务端差一天），也不要用 `toISOString().slice(0, 10)`（那是 UTC 日期，同一窗口是业务日的昨天）。`check:test-tooling` 扫 `tests/**` 拦这两种写法，只白名单该模块与 `tests/unit/config/monitor-data.spec.js`（后者断言固定 epoch 的本地墙钟展示串，属显示契约）。
- **产品侧的「今天」只走 `src/config/business-date.ts`（#409，ADR 0082）**：`businessToday()` / `businessMonth()` / `businessNowLocal()` 同样按 `Asia/Shanghai` 投影，与服务端 `LocalDate.now()`/`LocalDateTime.now()` 同源。浏览器在 UTC 时业务日 00:00–08:00 两侧会与服务端差一天：人事「待入职」标签与统计卡数字相反、报销预填发生日期直接 201、预约取消按钮与开始时间校验方向反了。`check:test-tooling` 现在**同时扫 `web/src`**（日期分量与时刻分量都拦）；`src` 侧白名单只有三处显示契约——`src/work/workbench.ts`（页头「11 月 3 日 周二」）、`src/config/monitor-data.ts`（慢 SQL 时间戳）、`src/config/user-export.ts`（导出文件名时间戳）。打卡页的秒级钟面走 `businessClock()` 而不是白名单：打卡时刻以服务端为准，钟面必须与之同源。它们展示用户本机墙钟、不是业务日推导，**逐文件**白名单，**不是先例**：新增文件照写本地时区推日期会被拦下。
  复现分叉窗口不必等 UTC 16:00：CI runner 口径下分叉窗口只占 8 小时/天（UTC 16:00–24:00）；`TZ=Etc/GMT+12`（UTC−12）把「本地日落后业务日」拉到 20 小时/天（只在 UTC 12:00–16:00 重合），任意时刻大概率直接复现。`TZ=UTC` / `TZ=Asia/Shanghai` / `TZ=Etc/GMT+12` 三档都要绿：单测里不许按时区跳过断言，否则最容易暴露缺陷的那一档反而空转。门禁按整段文本匹配（不逐行），Prettier 折行后的 `.toISOString()` / `.slice(0, 10)` 同样拦下。
  写死瞬间的用例优先传 `new Date('…Z')` 而不是 `new Date(2026, 2, 5)`：后者按进程时区构造，同一行断言在 UTC 与 `Etc/GMT+12` 下指的不是同一个瞬间。三档由 `npm --prefix web run test:unit:tz`（`web/scripts/run-unit-tz.mjs`）一键复跑：两份 business-date spec 加四个消费方（`hr`/`schedule`/`expense`/`attendance`）与打卡页的跨口径用例，在 UTC / Asia/Shanghai / Etc/GMT+12 下都必须绿；`verify.sh` 只跑单档，三档是这条入口加人工例行。

  **回归用例的固定瞬间必须落在「CI 实际进程时区」的分叉窗口内，且必须真的执行旧实现**。两个坑各踩过一次：

  - 选 15:30Z 以为「东京窗口」够了——那一瞬间在 `TZ=UTC` / `Asia/Shanghai` / `Etc/GMT+12` 下旧写法都得到与业务日相同的日期，只有东京进程时才红，而 CI 是 UTC，等于一条恒绿断言。要 UTC 下变红就得落在业务日 00:00–08:00（UTC 16:00–24:00），如 16:30Z。
  - 用 `Intl.DateTimeFormat(..., { timeZone })` 换个时区格式化同一瞬间，只是把「业务日」重算一遍，并没有执行旧实现；对照断言必须真的跑旧路径（可用 `process.env.TZ` 钉浏览器时区后调旧方法，`finally` 还原）。
  - 门禁会拦这类对照样本里的本地取日调用形态（本文件被 `check:test-tooling` 扫描），方法名用数组间接取并绕开注释里的字面量。

- e2e helper 等**确认态正信号**——持久化完成后才出现的 UI 状态（如上传行内出现「删除」按钮与文件大小），不等上传开始时乐观渲染的名字；等错信号时守卫会静默拒绝，失败点落在后续无关断言上（#192）。
- project：`desktop-chromium` / `mobile-chromium` / `desktop-webkit` / `mobile-webkit` 全量；`desktop-1440-chromium` 只跑 `compatibility-pages.spec.ts`。CI 门禁只跑 Chromium 两档，也只装 chromium（ADR 0070）。
- 冒烟入口与并发（#613 T13）：`E2E_PREVIEW=1` 时 Playwright 的 webServer 改用 `npm run preview -- --host 127.0.0.1 --port 9530`（需先 `npm run build:prod:vite`），CI 在 Nx `web:build` 之后用预览跑 Chromium 两档，省去 dev server 按需转换；`PLAYWRIGHT_WORKERS` 显式控制并发（CI=3，本地不设走默认）。真栈 e2e-stack 保持 `workers: 1` 与 `fullyParallel: false`（真实 API、共享数据与重置顺序不可并发）；其 `uiLoginByApiExpectWork` 走真实登录接口 + 会话 cookie 跳过登录表单填写：60 个用例的 82 处表单登录中 79 处改用该 helper，保留 3 处表单登录与 5 处显式 `uiLogin` 断言（登录 UI 与落点仍由 `p0-1-auth` / `p1-9-workbench` 单独覆盖）。
- **报告路径按 Playwright config 所在目录解析**：`tests/e2e-stack/` 与 `tests/security/` 的 JSON/JUnit 落在各自 `test-results/` 下，接口与 mock 套件在客户端根 `test-results/`。每次运行会清空自己的 outputDir，手工连着跑多套时先归档再跑下一套（`scripts/test-round.sh` 已内置归档顺序）。
- **间歇用差异定性，不悬置**：套件内红、隔离单跑绿 ⇒ 顺序/并发依赖，直接进取证；套件内同用例两连红即停按「间歇」处理。「留观」必须带触发条件（再复现即根因）——#169 轮留观的 p0-3 附件竞态拖到 #192 轮才根因，多烧两轮套件。
- **失败取证**：先看用例目录下的 `error-context.md`（页面快照 + 错误）；更深证据解 `test-results/<用例>/trace.zip`——`*-trace.network` 查请求是否发出与响应体、`*.trace` 查 console/pageError、`screencast/` 按文件名 epoch-ms 挑点击前后帧看 toast/校验错误。隔离复跑会覆盖 retain-on-failure 留下的 trace，取证前先拷走。
- 生产构建有 CSP（#139）：mock 预签名上传使用 `http://localhost:9000`（`connect-src` 默认放行源），不要再用 `objects.test` 之类的外部主机。
- WebKit 会把 ResizeObserver 循环上报成 `pageerror`；用 `tests/e2e/helpers/known-noise.ts` 只过滤这一条，其他错误仍失败。
- 栈内测试夹具速查（写新 `tests/api` / `tests/e2e-stack` 前先核对签名，不要猜 `loginAs`）：
  - 接口套件 `web/tests/api/helpers/api.ts`：`Api` 类提供 `login`/`token`/`call`/`code`/`envelope`/`raw`/`anonymous`（及 `createUser`/`assignRoles` 等导出函数）。
  - e2e 栈 `web/tests/e2e-stack/helpers/oracle.ts`：`Oracle` 类提供 `call`/`codeOf`/`raw`/`workList`/`upload`/`approve`。
  - 考勤共享夹具 `web/tests/helpers/attendance-fixture.ts`：`findFreeWorkday`/`pickFreeWorkday` 与 `createDisposableAttendanceUser`（p0-11/p0-12/i-attendance 共用）；空闲工作日耗尽时抛出带 `./scripts/test-round.sh fast` 与 `docker compose down --volumes --remove-orphans` 恢复命令的明确错误。
  - 附件直传接口：申请凭证 `POST /admin/attachments/uploads`、完成确认 `POST /admin/attachments/{attachmentId}/complete`。

## 服务端

- 编译先行：改装配签名或贴着既有代码边界重构后，先 `mvn -pl lingshu-oa-server -am compile`（秒级）再进全量 test——漏回构造参数、Edit 边界重复声明这类错不必等全量回环暴露。
- 服务/控制器用纯 Mockito，不启动 Spring：service 构造注入 `mock(Repository.class)`（ADR 0086，如 `new SysConfigServiceImpl(configRepository, redisTemplate)`），不再 mock Mapper 或反射注入 `baseMapper`；`CrudRepository` 继承的 `getById`/`save`/`updateById`/`removeById` 等无 Wrapper 通用方法直接在 Repository mock 上 stub/verify（注意 `updateById`/`removeById` 返回 boolean，不是影响行数）。
- Repository 里的 `LambdaQueryWrapper` 方法若直接单测，仍需先初始化 MyBatis-Plus 元数据，否则抛 `can not find lambda cache`：
  `TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Entity.class)`。
- 若直接 mock `BaseMapper`（只读 Repository 包装或底层映射），其重载要类型化 matcher：`selectList(isNull())`、`insert(any(Entity.class))`、`update(isNull(), any())`；裸 `any()` 会编译歧义或匹配不到。
- MyBatis `Interceptor` 的签名覆盖以走真实 `Plugin` 装配的合同测试为准：单测直调 `intercept()` 绕过 `@Signature` 匹配，签名漏注册时照样全绿（#151 曾因此漏掉 `update` 签名，靠评审才抓住）。
- 新增或改断言先证明它会红：临时去掉被保护的行为（删掉 SQL 的 `<include>`、把文案改回旧值、拆掉签名注册），确认新断言变红并指名到语句/路径，再恢复。仍绿说明断言没落在被保护的那条路径上——绿的摆设比没有更贵（#198 的护栏与契约测试都是这么验的，护栏另加了「解析到 0 条语句即红」的防呆）。
- 值的解析器先钉边界测试：`LocalDateTime.parse` 默认 SMART resolver 会把 `2026-02-30` 改成 `02-28`；要「只认一种形状」必须 `uuuu` + `ResolverStyle.STRICT`（#245 `SessionTime` 是现成例子）。
- 文件上传用 `@TempDir` + `MockMultipartFile`；S3 相关 mock `S3Client` / `S3Presigner` 返回 `Presigned*Request` 的 mock，`url()` 直接 stub。
- 真实 Spring 合同测试沿用现有 `@SpringBootTest` + H2 + 内存 Redis，不需要本地 PostgreSQL/Redis；它们全在装配模块 `lingshu-oa-server`。单测随域模块走：多数是纯 Mockito；少数需要装配资源的两例（`OpenApiExposureConfigTest` 读 profile YAML、`ProcessEngineCutoverTest` 起真 Flowable + BPMN 夹具）仍留在域模块，资源由 pom 的 `testResources` 从 `lingshu-oa-server` 复制。合同测试签发访问凭证走 `TestAuthTokens.token(userId, username)`（委托 `TokenSessionService` 签发 Sa-Token Access Token；不是 `issueAccessToken`），Jackson 3 包名为 `tools.jackson.databind.*`（不是 `com.fasterxml.jackson.databind.*`），认证拦截顺位（`@Valid` → `@BackofficeCheck` → `@SafeCheck` → `@OperLog`）由 `BackofficeAuthorizeContractTest` 与 `SafeAuthContractTest` 共同钉住。
- **H2 与 PostgreSQL 并发语义差异**：合同测试的 H2 运行在 `READ COMMITTED`，绿灯可证明行锁串行化，但不会暴露 PostgreSQL 下的真实锁等待、唯一冲突事务恢复（保存点/新事务）与 `FOR UPDATE` 顺序差异；涉及 `FOR UPDATE`、唯一键冲突或并发的改动须按 `CODING_STANDARDS.md` 核查锁序与事务内首条 SQL，并用 `make db-integration` 的真实 PostgreSQL 合同验证（#639 T02–T05 已覆盖审批、权限、考勤、报销、人事、日程、公告、知识库与附件域）。
- **源码定位跳过构建产物**：在 `server/` 找源文件优先用 `git ls-files` 或 `rg --files`（自动跳过 `.gitignore` 中的 `target/` 与 JaCoCo 报告），避免原始 `find server` 混入编译产物。
- test profile（`lingshu-oa-server/src/test/resources/application-test.yml`）统一关闭环境绑定的 health contributor（redis/mail/diskspace；datasource 走进程内 H2 不关）：合同测试无外部环境，`/actuator` 暴露面合同只钉暴露面与匿名白名单、不看聚合健康真相，而 Boot 的 `RedisHealthIndicator` 等直连自动配置的 factory——本地有 Redis 掩盖了 CI 裸 runner 无 Redis 导致 `/actuator/health` 503（此前 `ObservabilityContractTest` 曾被迫在类上单点 `@TestPropertySource` 关同一个配置，`ActuatorExposureContractTest` 漏配即 CI 两连红）。新的环境绑定 contributor 要关就进该文件统一管理，不要再类上单点。
- 要起真实服务做验证（非合同测试）时：连 Compose 栈的 PostgreSQL/Redis（5432/6379，账号 `lingshu`/`lingshu`，库 `lingshu_oa`），`java -jar target/lingshu-oa-server.jar --spring.profiles.active=dev --server.port=8801`；若复用含 demo 迁移的卷，加 `--spring.flyway.validate-on-migrate=false`，更推荐用 `SPRING_DATASOURCE_URL` 指向自己建的临时库。不动 8800 的栈，测完 DROP 自己建的临时库。
- 每份 H2 schema 只裁到该组用例需要的表，**不是全库**：`auth-contract-schema.sql` 只有 `sys_user` / `sys_menu`（没有角色与授予行，配置 gate 恒拒绝），所以逐字段校验用例放那里成立（校验先于 gate），正向路径要用 `FlywayMigrationContractTest`（真迁移 + 种子授予）。新增合同测试前先看它挂的 schema 有没有你要的表。脚本由 `@Sql` 在每个测试方法前重放，状态靠末尾的 `DELETE FROM` 重置，负例（插一条软删行之类）可以直接写。
- 加索引后必须用实发 SQL 验证执行计划：「索引建了 ≠ 优化器会用」——PostgreSQL 以 `EXPLAIN (ANALYZE, BUFFERS)` 验证，必要时 `ANALYZE <table>`；历史 MySQL 8.4 的 join 成本经验见 #185（原 MySQL optimizer hint 已随 #639 切换移除，仅保留 `idx_oa_process_user_create_time` 索引）。实发 SQL 抓取与 EXPLAIN 配方见 `perf/README.md`「SQL 取证纪律」。
- 单类/多类：`mvn -pl lingshu-oa-server -am test -Dtest=A,B -Dsurefire.failIfNoSpecifiedTests=false`；漏掉最后一个参数会因上游模块没有匹配用例而整轮失败。
- 只跑单模块（不带 `-am`）会因兄弟模块没进本地仓库而失败（`Could not find artifact ...lingshu-oa-common:<revision 的实际值>`）。这时 `mvn -pl lingshu-oa-common,lingshu-oa-framework install -DskipTests` 先装上游；**但 `install` 会把当前分支的构建写进 `~/.m2`**，验证完升级票（如 #331 的 Boot 4.2）后要清掉 `~/.m2/repository/com/lautung/lingshu/`，否则 main 上脱离 reactor 的构建会拿到别的依赖版本的 jar。单纯要看编译/跑单测优先用 `-am`，避免污染。版本自 ADR 0085 起是 CI-friendly 的 `${revision}`，`~/.m2` 按它的实际值分目录（`com/lautung/lingshu/<artifactId>/<revision>/`）；抬版本不会清理旧版本目录，跨版本切换构建时删掉整个 `~/.m2/repository/com/lautung/lingshu/` 最省事。
- 断言「某个类型的 bean 一个都不该有」时，**不要**按包名前缀豁免框架实现（如 `name.startsWith("org.springframework.")`）：应用自己注册 `@Bean CorsConfigurationSource → UrlBasedCorsConfigurationSource` 时，那个类也在 `org.springframework.web.cors` 下，前缀豁免会静默放过它、让断言退化成恒绿（#331 实测：注入标准写法后 filter 后列表仍为空）。正确做法是**零豁免断言空**，并补一条反证用例喂进框架自己的实现、确认检测逻辑报得出来；若未来框架确实重新注册了自带 bean，让断言变红、由人判断一次，失败关闭好过失败放行。
- 合同测试里钉框架类名会随框架版本失效：Spring 7.1 删掉 `HandlerMappingIntrospector` 时，`instanceof` 钉类名的排除会编译红——运气好；写成运行时反射/`isAssignableFrom` 就会静默失效。所以优先用上面那条「零豁免 + 反证」，而不是换成另一种形式的豁免。
- 收紧入参规则（新增 `@Valid`/约束）时，grep `tests/api` 与 `tests/e2e-stack` 的负例载荷：仍返回 201 不代表走到了命名分支，必要时用 `expectCodeAndMessage` 钉住稳定消息片段。
- 服务端合同测试同样受这条约束，且由 `npm run check:contracts`（`scripts/check-contract-assertions.mjs`）强制：断言 201 的用例必须同链钉 `$.message`；其余非 200 响应码（205/208/209/210 等）必须同链钉 `$.message` 或显式 HTTP `status()` 断言（205 文案由两个 producer 统一为「没有操作权限」，码加上 `status().isOk()` 已能指认分支）；同一检查还禁止控制器把 MyBatis 实体当 `@RequestBody`（含 `(required = false)` / 参数注解写法）、禁止 `*SaveRequest` 声明 `id`，以及规则 4 禁止 MyBatis XML 使用 PostgreSQL 不接受的 H2/MySQL 方言（反引号标识符、`IFNULL()`、`ESCAPE '\\'` 双反斜杠转义串；PostgreSQL 下 `ESCAPE '\'` 单反斜杠合法）。

## 安全套件

- **PR / 日常改动安全验收口径**（ADR 0030）：日常改动与 PR 级安全验收只要求 **76 条脚本定向扫描**（`node scripts/security-scan.mjs --out ...`）+ **22 条浏览器用例**（`web/tests/security/` 8 个 spec；其中 SEC-BRUTE-03/04 只在浏览器侧执行，不进脚本计数）+ **存储型 XSS**（`cd web && npm run test:security`），栈已运行时可直接单跑这两项；**ZAP 被动基线**由 `.github/workflows/security.yml` 每周一 03:00 UTC 周任务（及按需 `workflow_dispatch`）承载，仅在改动响应头、CSP、nginx 配置或匿名暴露面等 ZAP 关注面时按需本机补跑 ZAP。改认证/校验/错误语义家族（哨兵 `security` 链、`@BackofficeCheck`/`@SafeCheck`、201/205/208/209/210）或新增五域端点时，按 `docs/testing/plan/security-cases.md` §4 的族清单同步扩表并当轮实跑。
- **`security` vs `ci-security` 分工与前置**：
  - `./scripts/test-round.sh ci-security`：自带干净起栈（`down --volumes` + `up --wait` + 基线检查 + demo 冒烟），**不依赖 `BASE_SNAPSHOT`**，只需准备好 `ZAP_HOME`，适合本机单跑安全整轮与 CI 周任务。
  - `./scripts/test-round.sh security`：同时依赖 `ZAP_HOME` 与 `./scripts/test-round.sh clean` 产出的 `BASE_SNAPSHOT`（默认 `/tmp/lingshu-oa-base-snapshot`），会先校验前置再从 `BASE_SNAPSHOT` 同步恢复干净快照，用于 `all` 全流程或已有干净基线快照时的整轮复跑；缺失任一前置时均在任何 Docker 构建或容器操作前非零退出。
- **ZAP Core 2.17.0 准备**：默认 `ZAP_HOME` 为 `/tmp/zap/ZAP_2.17.0`，脚本同时校验 `$ZAP_HOME` 目录与可执行 `$ZAP_HOME/zap.sh`。首次准备（GitHub 资产名是 `ZAP_2.17.0_Core.zip`，不是 Linux `tar.gz`）：

  ```sh
  mkdir -p /tmp/zap
  curl -L -o /tmp/zap/ZAP_2.17.0_Core.zip \
    https://github.com/zaproxy/zaproxy/releases/download/v2.17.0/ZAP_2.17.0_Core.zip
  # 校验和来自 GitHub Release API 的资产 digest，与本机实下载计算结果一致（#529）
  echo "0cb73b7f72d12c263fb61de304edb82a455d7aa4e1813c216c061765c306f5b7  /tmp/zap/ZAP_2.17.0_Core.zip" | shasum -a 256 -c -
  unzip -q /tmp/zap/ZAP_2.17.0_Core.zip -d /tmp/zap
  chmod +x /tmp/zap/ZAP_2.17.0/zap.sh
  ```

  macOS 重启会清空 `/tmp`；如需长期本地复用，建议解压到常驻目录（如 `~/.cache/lingshu-oa/zap/ZAP_2.17.0`），运行时用 `ZAP_HOME=~/.cache/lingshu-oa/zap/ZAP_2.17.0` 覆盖。

- 完整 ZAP HTML/JSON 留在 `/tmp/security-evidence-full/<轮次>/`，逐轮原始证据只留 CI artifact 与本机 `docs/testing/evidence/`（不入仓）；`check-docs` 拦单文件 >100KB、单轮 >5MB，`test-round.sh` 每轮收尾会自动跑它。

## CI 门禁

- PR 一律 draft 创建：draft 期间的推送不触发 CI，`ready_for_review` 与转正后的 `synchronize` 才跑（ADR 0070）。本地 `verify.sh` 仍是提交前门禁。
- PR job 内容（#613 T14 / #646）：backend 安装根依赖后用 `npx nx run server:verify`（等价 `mvn -B -ntp verify`：测试 + 聚合覆盖率 + boot jar 一条生命周期），随后在 GitHub runner 自带 Docker 上用 Testcontainers 真实 PostgreSQL 运行 `server:db-verify` 与 `server:db-integration`（`TZ=Asia/Shanghai`，Nx 目标 `cache: false`，`fresh` 模式绕过 Nx 任务缓存）；frontend 在官方 Playwright 容器里 `npx nx run web:verify-ci`（verify-static + 覆盖率单测）+ `npx nx run web:build`（复用同一 typecheck 任务结果 + 纯 vite 构建）+ Chromium 两档 mock e2e（`E2E_PREVIEW=1` 复用构建产物、`PLAYWRIGHT_WORKERS` 可调），不再单独装浏览器。镜像不在 PR 构建，push dev/main 由 Regression 构建（ADR 0070、0077、0083、0108）；Regression/Security 的 Compose 栈使用 `compose.yaml` 的 PostgreSQL 服务与固定 `COMPOSE_PROJECT_NAME`。原生命令（`npm run verify:ci`、`mvn verify`）保留为回退。
- 手动入口（#613 T14）：`gh workflow run ci.yml -f mode=<affected|full|fresh|regression|benchmark>`，只接受枚举、不接受任意命令；`full`/`fresh` 复用 backend/frontend（`fresh` 绕过 Nx 任务缓存），其余运行对应手动 job（`scripts/check.mjs --base origin/dev` / `test-round.sh ci-stack` / `bench.mjs run B10`）。不替代受保护门禁。所有 workflow 由 `check:ci-workflows`（`scripts/ci-workflow-selftest.mjs`）静态守卫必需检查名、draft/文档/fail-closed、枚举、固定 SHA、权限与缓存边界。
- Job Summary（#613 T14，Q41）：`scripts/ci-run.mjs` 记录各阶段耗时，`scripts/ci-summary.mjs` 在 `if: always()` 步骤输出基准/运行链接、affected 观察、阶段耗时与 Runner 累计、缓存与工具版本、前后端覆盖率；失败也会输出。
- affected 观察（#613 T15）：`changes` job 以 `fetch-depth: 0` 运行 `scripts/ci-affected.mjs`（PR 取目标分支共同祖先；push 取上次同分支成功 CI 提交，不可得回退 `event.before`；首次/浅历史/基准缺失/检测失败/无法分类回退全量），结果只进 Job Summary，**不进入任何 `if:` 也不缩小门禁**。切换为按 affected 缩范围须先取得无漏检对照证据并单独评审（ADR 0108）。
- 缓存与信任边界（#613 T14）：根 `package-lock.json` 与 `web/package-lock.json` 分别配置 npm 缓存（backend 只根锁，frontend 两锁，regression/security web 锁），Maven 缓存绑定 server POM，Playwright/ZAP/Buildx 缓存沿用既有键与 scope；Nx 任务缓存只在工作区本地，CI 不上传也不跨运行恢复，防止不可信 PR 注入。
- 覆盖率与单测同一轮：`verify:ci` 末位是 `test:unit:coverage`，CI 的 summary 与 artifact 读这一轮的 `coverage/coverage-summary.json`，不再单独跑 `npm run coverage`。
- `@playwright/test` 必须是精确版本，且与所有 workflow 里 `mcr.microsoft.com/playwright:v<X>-` 的 `<X>` 完全一致；`check:test-tooling` 遍历 `.github/workflows/*` 校验，零引用也算漂移（#315）。升级时三处 workflow 的 tag 要一起改。
- Node 版本三处必须一致：`web/package.json` 的 `engines.node`、各 workflow 的 `node-version`、`web/Dockerfile` 的 `FROM node:<major>.<minor>`（Dockerfile 只比到 minor，官方镜像不发带 patch 的 tag）。没有 `engine-strict` 时 npm 只发 `EBADENGINE` 警告，所以「只改一处」会静默分叉并在 #326 那样照样全绿；`check:test-tooling` 拦这一条，自测注入点在 `scripts/self-test-checks.mjs`。当前基线是 Node 22.24.0；`jsdom@31` / `vitest@5` / `chokidar@6` 等依赖的 `engines` 下限是 `^22.22.2`，低于它会刷 `EBADENGINE`，所以升依赖前先确认基线够高。
- JDK 主版本四处必须一致：`server/pom.xml` 的 `<java.version>` 与 `<maven.compiler.release>`（这两者也要彼此一致）、各 workflow 的 `java-version`、后端 Dockerfile 的**构建阶段**（`maven:<ver>-eclipse-temurin-<jdk>`）与**运行阶段**（`eclipse-temurin:<jdk>-...`）。`ci.yml` 不构建镜像，所以 #327 把构建升到 JDK 27、运行升到已 EOL 的 JDK 24 时 CI 照样全绿——`check:test-tooling` 同样拦这一条，逻辑比对到主版本（镜像 tag 的补丁号各自独立演进，钉死会每轮误报）。
- 版本口径只有一个（#431、ADR 0085）：`web/package.json` 的 `version`、`server/pom.xml` 的 `<revision>`、发布 tag 三者逐字相等；模块 POM 的 `<parent>` 与兄弟依赖一律写 `${revision}`，不出现字面版本。`check:version`（`web/scripts/check-version.mjs`）在 `verify:static` 里拦六处：本项目坐标写死版本（含 `SNAPSHOT` 形态）、父 POM 自身 `<version>` 不是 `${revision}`、模块自己声明 project 级 `<version>`、`<revision>` 与 `web/package.json` 分叉、`web/package-lock.json` 两处 `version` 没跟着抬、`release.yml` 的版本步退回 `::warning::` 或主三元组比较。workflow 里 `run:` 写 `${revision}` 必须与 `$` + `{{` 隔开，否则被当成表达式（`check:test-tooling` 扫上下文白名单，按需用 `actionlint` 复核）。它守的是「比了但永远不触发」这类无红点的漂移——`1.0.0` 与 `1.0-SNAPSHOT` 的主三元组相同，旧检查对它们恒通过。
- 发布镜像必须是 `linux/amd64,linux/arm64` 的 manifest list，且两个 Dockerfile 的构建阶段钉 `--platform=$BUILDPLATFORM`（#430、ADR 0084）。三条断言都在 `check:test-tooling` 里：`release.yml` 恰好两处 `platforms:` 且逐处等于 `linux/amd64,linux/arm64`、两个 Dockerfile 的构建阶段钉了 `$BUILDPLATFORM`、`release.yml` 有 `setup-qemu-action`。任何一条回退 CI 都是绿的——单平台时缺陷只在 arm64 用户机器上报 `no matching manifest`，漏钉 `$BUILDPLATFORM` 只是变慢，漏 QEMU 的报错又指向基础镜像。**`manifest inspect` 不能替代真跑**：它能证明条目存在，证明不了 arm64 镜像能启动；GitHub 托管 runner 没有 arm64，所以这一步只能在发预发布标签时到 arm64 宿主上人工 `docker run`。
- 依赖升级 PR 的假绿有两个来源，都要先核再合：一是 `ci.yml` 不构建任何 Docker 镜像，Dockerfile 类 PR 的绿灯完全没验证新镜像；二是没有 `engine-strict`，跨 Node 决赛的 `EBADENGINE` 只是警告。`dependabot.yml` 已对 `node` / `maven` / `eclipse-temurin` 的 `semver-major` 加 `ignore`，大版本跳升改为人工成组发起。
- 读失败日志：`gh run view <run-id> --log-failed` 在 run 未结束时只回 `still in progress`；改走 job 日志时要带 `--allow-escape-sequences` 再去 ANSI，否则 gh 直接拒绝输出：
  ```sh
  gh api --allow-escape-sequences repos/<owner>/<repo>/actions/jobs/<job-id>/logs \
    | sed 's/\x1b\[[0-9;]*m//g' | grep -E '\[ERROR\]|Tests run:.*(Failures|Errors): [1-9]'
  ```
  job-id 从 `gh pr checks <n>` 的链接里取。
- 判绿看 `gh pr checks` 的 `Backend tests and package` / `Frontend quality, smoke tests, and build` 两行，别用「有无 fail」计数：CodeQL 在 PR 上常年是 `skipping`/`neutral`，按计数判会误判。
- Maven Central 偶发 `429 Too Many Requests`，症状是 job 几十秒就挂、连 parent POM 都没读到。这是上游限流不是代码问题：`gh run rerun <run-id> --failed` 重跑即可。

## 主栈回归

- `.github/workflows/regression.yml` 拆成三个并行 job（ADR 0077）：`stack-e2e`（Buildx 构建镜像 → `SKIP_BUILD=1 API_ROUNDS=1 ./scripts/test-round.sh ci-stack`）、`compat-chromium`（Playwright 容器 + `compat-static`，Chromium 三档）、`compat-webkit`（同左，WebKit 两档）。墙钟由 `stack-e2e` 决定。
- `stack-e2e` 用 `docker/bake-action` + `docker-bake.hcl` 并行构建 server/web 镜像并 `load`（#613 T16：串行构建实测 backend 158s、web 31s，并行后 web 被 backend 覆盖；两个目标各自保留 `type=gha` 缓存 scope=server/web，POM/锁文件不变时依赖层命中）；tag 由 `COMPOSE_PROJECT_NAME=regression` 派生成 `<项目名>-<服务名>`；脚本内 `SKIP_BUILD=1` 走 `--no-build`，镜像缺失时直接报错，不会悄悄回退成源码构建。源码构建路径（`docker compose build` / Dockerfile）保持不变。
- 兼容任务策略（#613 T16 评估）：两种 compat job 各自 `npm ci` + `compat-static`（内部 `build:prod`：typecheck + vite build，约 10–15s）并跑静态兼容矩阵。曾比较「shared dist artifact」方案：需新增构建 job（npm ci+build+上传约 20s）且让两个 compat job 依赖它，省下的是两个 job 各约 10–15s 构建，Runner 净收益接近 0、wall 无改善且增加失败面（缺 dist 静默空跑），故保留各 job 自行构建；若未来 compat 测试时长缩短到构建占比显著，再重评。
- `.github/workflows/regression.yml` 用 `concurrency: regression-${{ github.ref }}` + `cancel-in-progress: true`：同一分支（dev 或 main）的后续 push 会取消正在跑的前一个 Regression，状态是 `cancelled`，不是失败。
- 合并 PR 后若同一分支紧接着又有合并：先等 merge commit 的 CI + Regression 绿，或事后对 merge SHA `gh run rerun <run-id>`；若接受后续 run 覆盖，在票/PR 里写清被取消的 run 与覆盖它的 run。

## 等待与判读

- **CI 用 `gh` 自带的 watch**：`gh pr checks <n> --required --watch --fail-fast`，不要手写 `until` 轮询 GitHub。手写条件把状态名写错（`PENDING` vs `IN_PROGRESS`）会立即退出并伪报完成，2026-12-11 实测两次守卫全废。更省事的是打开仓库 auto-merge 后转 ready 即 `gh pr merge <n> --auto --squash --delete-branch`，连等都不用等。
- **draft→ready 要看最新一条 run**：draft 期间推送触发的 run 里 code job 被 `if` 跳过，`gh pr checks --required --watch` 会拿这条旧 run 以 0 退出，看起来像绿。转 ready 后用 `gh run list --branch <分支> --limit 2 --json databaseId,createdAt,event,status,conclusion` 找 `createdAt` 最新的 run（`ready_for_review` 触发），再 `gh run watch <id> --exit-status`。
- **`gh run watch` 的退出码不是 CI 结论**：TUN 等网络下 watch 自身会以 `can't assign requested address` 退出 1，而 run 实际全绿。退出码非零时用 `gh run view <id> --json status,conclusion` 或 `gh pr checks <n>` 的最终 bucket 复核，别直接判红。
- **守卫带超时**：`verify.sh`、整套测试这类没有原生 watch 的任务用 `timeout 1800 bash -c 'until <条件>; do sleep 10; done'`，超时退出并打印日志尾部。条件不可达时（写错标记、写的一侧静默失败）能自己结束，不无限空转。
- **完成通知优先**：起完 `run_in_background` 的后台任务就结束本轮，交给 task-notification 续跑；中途只在首个关键节点查一次，确认没跑歪，之后不再轮询（2026-11-01、2026-12-02 与 2027-01-01 #613 三次复发；#613 单轮 367 次 `sleep 20` 轮询耗掉约 2.1 小时）。同轮内 `sleep N; tail` 前台轮询由 ZCode PreToolUse hook 拦下（前台 `sleep ≥ 5s` 直接 deny 并提示改后台 + 完成通知）。
- **退出码写进日志本身**：`脚本 > log 2>&1` 与 `echo "exit=$?" >> log` 分成两条命令；合成一条时终止信号会让 `exit=` 落不进去，后续任何 `grep "exit="` 的等待就永远不满足（2026-12-10 空转 3 小时代价）。判读成败只看日志内容与结果数字，不看包装层。
- **`API_ROUNDS` 要与 CI 对齐**：默认 2，`.github/workflows/regression.yml` 用 1。本地按默认跑会多造一轮数据，列表类断言可能因此翻页失配。复现 CI 数据态用 `API_ROUNDS=1`；压数据态问题用默认 2。
- **判 flaky 必须给出机制**：断言时红时绿时，先说清「什么条件下红、什么条件下绿」（数据量、分页、时序竞态）。给不出机制的按确定性缺陷修；「单独复跑就绿」不是结论，只是线索。

## 覆盖率

- `./scripts/coverage.sh`：两端一起跑并打印汇总；CI 用它同一份 `scripts/coverage-summary.mjs` 输出 summary。
- 覆盖率只报告、不卡红；`npm run verify` 与 `scripts/verify.sh` 不包含覆盖率步骤。
- 服务端 JaCoCo 聚合报告在 `lingshu-oa-coverage-report/target/site/jacoco-aggregate/`；分母口径与排除项见 README「测试与覆盖率」。
- `@vitest/coverage-v8` 必须与 `vitest` 同版本，`npm run check:test-tooling` 会校验。

## 门禁自测

`npm run check:self`（`scripts/self-test-checks.mjs`）给静态门禁本身做反向验证：在 mktemp 隔离工作副本中往受控文件注入一处已知违规，断言对应 check 脚本**退出码非零并指名注入口**，跑完清理临时副本；真实工作区全程只读，并发运行由锁互斥（#536）。

为什么需要：`check-*.mjs` 的「能变红」若只靠人肉临时验证，样本会天然偏向主流文件类型。#314 的零容忍门禁就这样漏掉了 `Makefile` 与 `.env.example`——验证时用的是 `.md`，恰好绕过盲区，门禁绿着但漏检真实存在。用例里保留这两个样本，正是为了不让同类回归静默复发。

新增或修改 check 脚本时，在 `cases` 里补一条注入用例；基线不绿、注入后仍绿、或变红但未指名注入点，三种情况都会报错。仓库根 `scripts/` 下工具的行为自测（如 `scripts/security-scan.mjs` 的 `check:security-report`、`scripts/check-container-hardening.mjs` 的 `check:container` `--self-test`、`scripts/zap-baseline.mjs` 的 `check:zap-baseline`、`scripts/perf-ops-selftest.mjs` / `scripts/perf-mixed-selftest.mjs` / `scripts/test-round-selftest.mjs` / `scripts/branch-prune-selftest.mjs` / `scripts/local-scripts-selftest.mjs`——它们在临时目录副本或离线 stub 上注入违规/模拟环境，不修改真实工作区）同样接入 `web/package.json` 的 `verify:static`。

业务日期门禁（#406/#409）的两个注入形态要分开保留：进程本地时区推日期（`getDate()/setDate()` 那条链）与 ISO 日期切片（`toISOString().slice(0, 10)`）。它们的红点不同——前者是「跟随 runner 时区」，后者是「取 UTC 日期」——只测一种会让另一种静默复发。每条用例的 `expectPattern` 必须点名注入的 `file:line`：只匹配错误头里的固定文案，等于没验证「变红但点名了注入点」。第三个样本保留 ISO 切片的**折行**形态（`new Date()` 换行接 `.toISOString()` 再接 `.slice(0, 10)`）：Prettier 的 `printWidth: 100` 会把长链折成这个形状，逐行扫的门禁对它整类漏检，样本就是防止门禁退化回逐行匹配。

#409 把同一门禁扩到 `web/src` 并补了七条 src 侧样本：本地时区推日期、ISO 日期切片、非白名单文件里的 `setDate` 链、浏览器墙钟时刻分量（`getHours/getMinutes`）、本地墙钟取星期（`getDay`）、白名单按完整路径而非前缀匹配、打卡页写回浏览器墙钟即转红（证明它已不在白名单）。第三条专防「白名单变成黑域」——白名单只该放过点名的显示契约文件，同目录别的文件写同样写法仍要红。扫描范围与白名单分开两处（`tests/**` 一份、`src/**` 一份），不是同一份白名单套两个目录。

「白名单按完整路径而非前缀匹配」这条必须用**与白名单项同词干**的文件才具判别力：仓库里现成的相邻文件（如 `monitor-job.ts`）只共享 `src/config/monitor-` 前缀段，落在它上面的样本对「去扩展名后 `startsWith`」这类错误实现照样会红。所以这条用例走 `special: 'new-file'`：自测运行期创建 `src/config/monitor-data-probe.ts`、跑完 `finally` 删除（中断也会清）。把门禁改成词干前缀匹配时它必须变红——这是该用例的存在理由。
