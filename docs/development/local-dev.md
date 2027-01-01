# 本地启动与数据库

目标产品是**前端** `web/`（Vue 3.5 + Vite 8 + Element Plus + Pinia）配合后端 `server`（多模块 Maven；Spring Boot 4.2.1、JDK 21、Flowable 8.0.0 Process）。旧的 `管理端`/`员工端`/`其他` 前端不是目标产品。系统依赖（Maven、JDK 21、PostgreSQL 16（含 pgvector/pg_trgm/pg_stat_statements）、Redis）已装入环境镜像；update 脚本只刷新 `npm install` 与 `mvn -DskipTests install`。

测试命令见 `../agents/testing.md`；Compose 演示栈见 `compose-demo.md`。

工具链固定 Node `22.24.0`（`.nvmrc`，CI 与 `web/Dockerfile` 同源；错误版本会在根目录 `npm ci` 与 `scripts/check-node-version.mjs` 给出明确提示）。首次检出先 `npm ci`（根，安装 Nx 工程依赖）与 `npm --prefix web ci`，后端依赖按下方「后端启动」准备；`make check` / `make verify` 是统一验证入口，`npm`/`mvn` 原生命令仍可独立执行。新 worktree 用 `./scripts/worktree-add.sh <分支> <目录> [基线]` 创建，脚本会把根与 `web/node_modules` 一并准备好。

## 服务与端口

| 服务 | 位置 | 命令 | 端口 |
|---|---|---|---|
| 后端 lingshu-oa-server | `server/lingshu-oa-server` | 见下方启动说明 | 8800 |
| 前端 `web/` | `web/` | `npm run dev` | 9530 |
| PostgreSQL（pgvector） | 系统服务或 Compose `postgres` | `sudo service postgresql start` | 5432 |
| Redis | 系统服务或 Compose `redis` | `sudo service redis-server start` | 6379 |

前端 Vite 把 `/dev-api` 代理到 `http://localhost:8800`，所以后端必须在 8800 运行。客户端可见前缀仍是 `/dev-api`（`VITE_APP_BASE_API`）。

栈隔离（#613 T08）：开发栈（`docker compose up`，项目名沿用工作树目录名）的数据卷长期保留；测试轮（`scripts/test-round.sh`）默认经 `scripts/stack.mjs` 派生独立的测试栈——项目名 `lingshu-it-<worktree>-<hash>`（`STACK_PURPOSE=regression` 时 `lingshu-reg-*`）、20000 段独立宿主端口、独立子网 `172.31.<n>.0/24`、独立卷与基线快照目录，状态在 `.cache/stack/<用途>.json`，不会碰开发数据。`STACK_EXTERNAL=1` 可让测试轮打已有外部服务（`DEMO_ORIGIN`），并拒绝任何 `down --volumes`；`stack.mjs reset` 前核实归属（拒绝开发栈、dev 用途、外部服务与未知项目）。CI 显式设 `COMPOSE_PROJECT_NAME=regression` 时保持既有编排。手工排查可用 `node scripts/stack.mjs env|ensure|health|reset --purpose …`；perf 的 snapshot/restore 卷名随 `COMPOSE_PROJECT_NAME` 前缀（未设置时回落 `lingshu-oa`）。

宿主机 5432 被其他项目占用时，在仓库根建 `compose.override.yaml`（已 gitignore）覆盖 PostgreSQL 宿主端口，Compose 自动合并，不需要改 `compose.yaml`：

```yaml
services:
  postgres:
    ports: !override
      - "15432:5432"
```

## 后端启动

1. **用 JDK 21 编译和运行**（`java.version` / `--release` 21）。
2. **首次初始化与日常启动（#613 T07）**：
   - 首次检出先 `make bootstrap`（`node scripts/bootstrap.mjs`）：检查 Node `22.24.0`、根/Web 依赖、Maven 与 Chromium 浏览器，仅对缺失或过期项执行 `npm ci` / `mvn -B -ntp -DskipTests install` / `playwright install chromium`；stamp 在 `.cache/bootstrap/`，未变化时三样都跳过；`--check` 只检查不修复，`--skip-browsers` 跳过浏览器，`--force` 强制重装。
   - 日常启动：`make dev-server`（后端 8800）或 `make dev`（前后端，Ctrl-C 一起收掉）。`scripts/dev-server.mjs` 按需 bootstrap（跳过浏览器），只在 POM 或 `server/*/src/main` 比 `lingshu-oa-server/target/lingshu-oa-server.jar` 新时执行 `mvn -B -q -DskipTests -pl lingshu-oa-server -am package`（Reactor `-am` 把上游源码变更一起纳入，不再每轮 `mvn install`），随后 `java -jar ... --spring.profiles.active=dev`。`lingshu-oa-server` 的 `pom.xml` 已把 `src/main/resources/**` 打进 jar；若本地 jar 读不到配置，可临时加 `--spring.config.additional-location=file:./src/main/resources/`。
   - **多模块 Spring Boot 原生启动评估**：`mvn -pl lingshu-oa-server -am spring-boot:run` 会对上游非 Boot 模块执行该 goal 而失败；只在 server 模块运行又要求上游先 `install` 且源码变更不能自动生效。故默认保留 Reactor `package` + `java -jar`；回退路径不变：IDE 直跑主类（`dev` profile）或手动 `mvn -B -ntp -DskipTests -pl lingshu-oa-server -am package && java -jar lingshu-oa-server/target/lingshu-oa-server.jar --spring.profiles.active=dev`，生产打包语义未变。Vite 仍可独立 `make dev-client`。
3. Flowable 的 `ACT_*` / `FLW_*` 表由引擎按 `application-dev.yml` 的 `flowable.database-schema-update: true`、`flowable.history-level: full` 维护，空库首启动自动建表（PostgreSQL 下 `nullCatalogMeansCurrent` 等 Connector/J 专属属性已随 #646 移除；原 MySQL 时代的 #158 坑史只保留在归档说明）。本地起真实服务验证：连已有库 + `--spring.flyway.validate-on-migrate=false`，配方见 `../agents/testing.md` 服务端节。历史 MySQL/Activiti 7 的 Flowable 8 切库脚本已归档到 `server/sql/archive-mysql/flowable8-cutover/`，PostgreSQL 环境由 Flowable 8 直接建表，不再需要切库脚本。
4. OpenAPI / Swagger UI：只在 `dev` profile 下无需登录可读（`/v3/api-docs`、`/swagger-ui.html`）。Compose 演示栈（`dev,demo`）与 `prod` 都关闭这两个端点（#140）。界面入口在后台「系统工具 → 接口文档」（`/tool/api-doc`，#246）：页面挂载探测 `/v3/api-docs`，可用时给「打开 Swagger UI」按钮，未启用时只显示空态；Vite 与 nginx 为此各加了 `/v3`、`/swagger-ui` 两段同源转发。业务接口仍用请求头 `token`。
5. Compose 构建：本机 `docker compose build lingshu-oa-server` 直连 Maven Central 会被代理打断 TLS 握手，需带镜像源 `MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public docker compose build lingshu-oa-server`。
6. 来源地址与 `TRUSTED_PROXIES`（#262，ADR 0064）：本地直连后端默认不信任 `X-Real-IP` / `X-Forwarded-For`，限流与操作日志只认 socket 对端。要从本机模拟受信代理（例如手测限流按来源区分），启动前显式 `TRUSTED_PROXIES=127.0.0.1/32`；Compose 演示栈的配置见 `compose-demo.md`。

## 数据库初始化

后端连接 PostgreSQL 库 `lingshu_oa`（账号 `lingshu` / 口令 `lingshu`，与 `compose.yaml` 的 `POSTGRES_*` 默认值一致）。**推荐直接用 Compose 的 `postgres` 服务**（首次启动按镜像环境变量自动建角色与库，无需手工建库）；本机直连系统 PostgreSQL 时先建角色与空库（需已安装 pgvector/pg_trgm，且开启 `shared_preload_libraries=pg_stat_statements`）：

```sh
psql -U postgres -h 127.0.0.1 -c "CREATE ROLE lingshu LOGIN SUPERUSER PASSWORD 'lingshu';"
psql -U postgres -h 127.0.0.1 -c "CREATE DATABASE lingshu_oa OWNER lingshu;"
```

首次启动 `lingshu-oa-server` 时，Flyway 自动创建业务 `sys_*` / `oa_*` 表、索引/约束、三个扩展并写入基础种子。**唯一 canonical 迁移**是 `server/lingshu-oa-server/src/main/resources/db/migration/V1__baseline_schema_and_seed.sql`（PostgreSQL V1 基线，64 张业务表）；后续普通迁移从 **V2** 起、只维护 PostgreSQL 方言。演示迁移位于 `server/lingshu-oa-server/src/main/resources/db/demo-migration/`（仅 demo profile 追加，版本沿用 V100+ 段以与主 history 错位）。旧 MySQL 迁移（33 SQL + 41 Java + seed + demo）已移出生产 classpath，归档为 H2 合同测试的 test-only 历史 schema 来源与 `server/sql/archive-mysql/` 材料（见该目录 README）；新代码不要再向 H2 历史迁移里加版本。`ACT_*` / `FLW_*` 引擎表仍由 Flowable 根据 `application-dev.yml` 自动创建。

会话时区在容器 `timezone=Asia/Shanghai`、Hikari `connection-init-sql: SET TIME ZONE 'Asia/Shanghai'` 与 Jackson `GMT+8` 三处同源（ADR 0031）。

演示 profile 的种子分两类：结构性行由 Flyway 迁移（`db/demo-migration/`）只种一次；**带「今天」语义的行**（日程/会议室预约、人事的待入职档案、30 天内到期合同，以及落在未来的在职档案入职日）由 `demo/DemoScheduleSeeder`、`demo/DemoHrSeeder` 在每次启动时按业务今天重锚（只更新不插入，判重键是标题/工号/备注）。因此长期存活的本地卷不会让这些演示数据过期，不需要为了它们 `down --volumes`。

种子登录账号：**用户名 `admin` / 密码 `111111`**（初始密码使用 BCrypt；旧 MD5 密码会在首次成功登录后升级为 BCrypt；`admin` 通过种子角色「配置管理员」获得配置菜单权限，`userId=1` 不再特殊）。配置类接口由服务端 `configurationMenuGate` 按菜单授予统一判定；`user` 种子没有配置角色，只用于办事。生产环境需启用 `prod` profile，并通过 `JWT_SECRET` 注入至少 64 字节的 JWT 签名密钥。

### 旧 MySQL 数据与恢复材料（#646）

切换后 `compose.yaml` / `compose.prod.yaml` 只声明 `postgres-data` 卷，不再声明或挂载旧 `mysql-data`；宿主机上既有的旧 MySQL 卷（如 `<项目>_mysql-data`）不会被 `docker compose down --volumes` 删除，**任何清理/演练都不得删除它**。旧 MySQL 迁移、旧编排回滚说明与旧 Flowable 8 切库脚本整理在 [`server/sql/archive-mysql/README.md`](../../server/sql/archive-mysql/README.md)。

## PostgreSQL 运行与真实库验证（#639 / #646）

PostgreSQL + pgvector 是唯一运行目标；T01 的并行 `pg`/`pg-demo` profile 与 `compose.pg.yaml` 已在 T06 合并进 canonical 配置并删除。

- 数据源：`application-dev.yml` 默认 `jdbc:postgresql://localhost:5432/lingshu_oa`（`lingshu`/`lingshu`，驱动 `org.postgresql.Driver`）；`compose.yaml` 的容器内地址为 `jdbc:postgresql://postgres:5432/lingshu_oa`。
- V1 基线含 `vector` / `pg_trgm` / `pg_stat_statements` 三个扩展与 64 张业务表（V4 加 `kb_doc_version` 后共 65 张，ADR 0110）；容器已配置 `shared_preload_libraries=pg_stat_statements` 与 `timezone=Asia/Shanghai`。
- 真实数据库迁移验证：`make db-verify` 或 `npx nx run server:db-verify`（原生命令 `mvn -B -ntp -pl lingshu-oa-server -am test -Dtest=PostgresBaselineDbVerification -Dsurefire.failIfNoSpecifiedTests=false`，在 `server/` 目录执行）。需要 Docker：Testcontainers 起带 pgvector 的临时 PostgreSQL 空库执行 PG V1 基线与 V2/V3 后续迁移并校验表集合/种子/幂等/identity 序列/演示迁移/扩展，不触碰任何本地库/卷，Nx 目标 `cache: false` 结果不缓存。复用容器基座为 `com.lautung.lingshu.oa.support.PostgresTestDatabase`。
- 真实 PostgreSQL HTTP 合同与并发验证：`make db-integration` 或 `npx nx run server:db-integration`（原生命令 `mvn -B -ntp -pl lingshu-oa-server -am test -Dtest='Postgres*DbIntegration' -Dsurefire.failIfNoSpecifiedTests=false`，在 `server/` 目录执行）。需要 Docker，复用同一 Testcontainers 单例容器：每个测试类在 `@PostgresDbIntegrationTest` 下经 `PostgresDbIntegrationSupport.registerDatabase` 建独立空库并应用 `classpath:db/migration` 基线（演示路径追加 `classpath:db/demo-migration`），跑真实 HTTP 合同与并发写入；新测试类按 `Postgres*DbIntegration` 命名自动纳入。附件域测试另按随机端口启动真实 MinIO（`bitnamilegacy/minio:2025.7.23-debian-12-r5@sha256:6dabb4a2088c9a79908de3bc05f4586c23ad2182c8908e7e3acbf61c1467fb20`）。既有 H2 合同测试继续用 test-only 历史迁移来源（见 `../agents/testing.md`），真实 PG 测试逐步替代 H2 模拟。

## 本地 Node 版本

仓库基线是 Node `22.24.0`（`web/package.json` 的 `engines.node: ^22.24.0`，CI workflow 与 `web/Dockerfile` 同源；一致性规则见 `../agents/testing.md` 的「Node 版本三处必须一致」）。仓库根有 `.nvmrc`。本机默认 `node` 若高于基线（例如 24.x），`npm` 只会打印 `EBADENGINE` 警告、与 CI 行为分叉；跑 `npm --prefix web …` / `./scripts/verify.sh` 前先切到 22.24.0：有 nvm 时 `nvm use`，没有时下载官方 `node-v22.24.0-<os>-<arch>` 二进制并把其 `bin` 放到 `PATH` 前面（`export PATH=/path/to/node-v22.24.0-…/bin:$PATH`）。
