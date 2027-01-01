# 本地启动与数据库

目标产品是**前端** `web/`（Vue 3.5 + Vite 8 + Element Plus + Pinia）配合后端 `server`（多模块 Maven；Spring Boot 4.1.0、JDK 21、Flowable 8.0.0 Process）。旧的 `管理端`/`员工端`/`其他` 前端不是目标产品。系统依赖（Maven、JDK 21、MySQL 8、Redis）已装入环境镜像；update 脚本只刷新 `npm install` 与 `mvn -DskipTests install`。

测试命令见 `../agents/testing.md`；Compose 演示栈见 `compose-demo.md`。

工具链固定 Node `22.24.0`（`.nvmrc`，CI 与 `web/Dockerfile` 同源；错误版本会在根目录 `npm ci` 与 `scripts/check-node-version.mjs` 给出明确提示）。首次检出先 `npm ci`（根，安装 Nx 工程依赖）与 `npm --prefix web ci`，后端依赖按下方「后端启动」准备；`make check` / `make verify` 是统一验证入口，`npm`/`mvn` 原生命令仍可独立执行。新 worktree 用 `./scripts/worktree-add.sh <分支> <目录> [基线]` 创建，脚本会把根与 `web/node_modules` 一并准备好。

## 服务与端口

| 服务 | 位置 | 命令 | 端口 |
|---|---|---|---|
| 后端 lingshu-oa-server | `server/lingshu-oa-server` | 见下方启动说明 | 8800 |
| 前端 `web/` | `web/` | `npm run dev` | 9530 |
| MySQL | 系统服务 | `sudo service mysql start` | 3306 |
| Redis | 系统服务 | `sudo service redis-server start` | 6379 |

前端 Vite 把 `/dev-api` 代理到 `http://localhost:8800`，所以后端必须在 8800 运行。客户端可见前缀仍是 `/dev-api`（`VITE_APP_BASE_API`）。

栈隔离（#613 T08）：开发栈（`docker compose up`，项目名沿用工作树目录名）的数据卷长期保留；测试轮（`scripts/test-round.sh`）默认经 `scripts/stack.mjs` 派生独立的测试栈——项目名 `lingshu-it-<worktree>-<hash>`（`STACK_PURPOSE=regression` 时 `lingshu-reg-*`）、20000 段独立宿主端口、独立子网 `172.31.<n>.0/24`、独立卷与基线快照目录，状态在 `.cache/stack/<用途>.json`，不会碰开发数据。`STACK_EXTERNAL=1` 可让测试轮打已有外部服务（`DEMO_ORIGIN`），并拒绝任何 `down --volumes`；`stack.mjs reset` 前核实归属（拒绝开发栈、dev 用途、外部服务与未知项目）。CI 显式设 `COMPOSE_PROJECT_NAME=regression` 时保持既有编排。手工排查可用 `node scripts/stack.mjs env|ensure|health|reset --purpose …`；perf 的 snapshot/restore 卷名随 `COMPOSE_PROJECT_NAME` 前缀（未设置时回落 `lingshu-oa`）。

宿主机 3306 被其他项目占用时，在仓库根建 `compose.override.yaml`（已 gitignore）覆盖 MySQL 宿主端口，Compose 自动合并，不需要改 `compose.yaml`：

```yaml
services:
  mysql:
    ports: !override
      - "13306:3306"
```

## 后端启动

1. **用 JDK 21 编译和运行**（`java.version` / `--release` 21）。
2. **首次初始化与日常启动（#613 T07）**：
   - 首次检出先 `make bootstrap`（`node scripts/bootstrap.mjs`）：检查 Node `22.24.0`、根/Web 依赖、Maven 与 Chromium 浏览器，仅对缺失或过期项执行 `npm ci` / `mvn -B -ntp -DskipTests install` / `playwright install chromium`；stamp 在 `.cache/bootstrap/`，未变化时三样都跳过；`--check` 只检查不修复，`--skip-browsers` 跳过浏览器，`--force` 强制重装。
   - 日常启动：`make dev-server`（后端 8800）或 `make dev`（前后端，Ctrl-C 一起收掉）。`scripts/dev-server.mjs` 按需 bootstrap（跳过浏览器），只在 POM 或 `server/*/src/main` 比 `lingshu-oa-server/target/lingshu-oa-server.jar` 新时执行 `mvn -B -q -DskipTests -pl lingshu-oa-server -am package`（Reactor `-am` 把上游源码变更一起纳入，不再每轮 `mvn install`），随后 `java -jar ... --spring.profiles.active=dev`。`lingshu-oa-server` 的 `pom.xml` 已把 `src/main/resources/**` 打进 jar；若本地 jar 读不到配置，可临时加 `--spring.config.additional-location=file:./src/main/resources/`。
   - **多模块 Spring Boot 原生启动评估**：`mvn -pl lingshu-oa-server -am spring-boot:run` 会对上游非 Boot 模块执行该 goal 而失败；只在 server 模块运行又要求上游先 `install` 且源码变更不能自动生效。故默认保留 Reactor `package` + `java -jar`；回退路径不变：IDE 直跑主类（`dev` profile）或手动 `mvn -B -ntp -DskipTests -pl lingshu-oa-server -am package && java -jar lingshu-oa-server/target/lingshu-oa-server.jar --spring.profiles.active=dev`，生产打包语义未变。Vite 仍可独立 `make dev-client`。
3. Flowable 的 `ACT_*` 表由引擎按 `application-dev.yml` 的 `flowable.database-schema-update: true`、`flowable.history-level: full` 维护，空库首启动自动建表。坑史：Connector/J 8.x 起 `nullCatalogMeansCurrent` 默认 false，同服务器另一个库有 ACT_ 表时空库会被误判「引擎表已建」、误走 upgrade 链启动失败（#158）——已在 base `application.yml` 的 Hikari `data-source-properties` 钉回「当前库」语义，对所有 profile 与 URL 覆盖生效，删属性即复发。本地起真实服务验证：连已有库 + `--spring.flyway.validate-on-migrate=false`，配方见 `../agents/testing.md` 服务端节。从 Activiti 7 切库见 `server/sql/flowable8-cutover.md`。
4. OpenAPI / Swagger UI：只在 `dev` profile 下无需登录可读（`/v3/api-docs`、`/swagger-ui.html`）。Compose 演示栈（`dev,demo`）与 `prod` 都关闭这两个端点（#140）。界面入口在后台「系统工具 → 接口文档」（`/tool/api-doc`，#246）：页面挂载探测 `/v3/api-docs`，可用时给「打开 Swagger UI」按钮，未启用时只显示空态；Vite 与 nginx 为此各加了 `/v3`、`/swagger-ui` 两段同源转发。业务接口仍用请求头 `token`。
5. Compose 构建：本机 `docker compose build lingshu-oa-server` 直连 Maven Central 会被代理打断 TLS 握手，需带镜像源 `MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public docker compose build lingshu-oa-server`。
6. 来源地址与 `TRUSTED_PROXIES`（#262，ADR 0064）：本地直连后端默认不信任 `X-Real-IP` / `X-Forwarded-For`，限流与操作日志只认 socket 对端。要从本机模拟受信代理（例如手测限流按来源区分），启动前显式 `TRUSTED_PROXIES=127.0.0.1/32`；Compose 演示栈的配置见 `compose-demo.md`。

## 数据库初始化

后端连接 MySQL 库 `lingshu_oa`（`root`/`root`）。库不存在时先创建空库：

```sh
mysql -uroot -proot -h127.0.0.1 -e 'CREATE DATABASE IF NOT EXISTS `lingshu_oa` CHARACTER SET utf8mb4;'
```

首次启动 `lingshu-oa-server` 时，Flyway 自动创建业务 `sys_*` / `oa_*` 表并写入基础种子，迁移位于 `server/lingshu-oa-server/src/main/resources/db/migration/`；`lingshu-oa-server/src/main/java/db/migration/` 下还有 Java 迁移（如 V104），选下一个版本号时两个目录一起看。这是空库启动路径；由旧初始化脚本创建的现有库不会自动 baseline，切换前需另行安排 baseline。`ACT_*` / `FLW_*` 引擎表仍由 Flowable 根据 `application-dev.yml` 自动创建（空库首启动的当前限制见「后端启动」第 3 条与 #158）。

演示 profile 的种子分两类：结构性行由 Flyway 迁移（`db/demo-migration/`）只种一次；**带「今天」语义的行**（日程/会议室预约、人事的待入职档案、30 天内到期合同，以及落在未来的在职档案入职日）由 `demo/DemoScheduleSeeder`、`demo/DemoHrSeeder` 在每次启动时按业务今天重锚（只更新不插入，判重键是标题/工号/备注）。因此长期存活的本地卷不会让这些演示数据过期，不需要为了它们 `down --volumes`。

种子登录账号：**用户名 `admin` / 密码 `111111`**（初始密码使用 BCrypt；旧 MD5 密码会在首次成功登录后升级为 BCrypt；`admin` 通过种子角色「配置管理员」获得配置菜单权限，`userId=1` 不再特殊）。配置类接口由服务端 `configurationMenuGate` 按菜单授予统一判定；`user` 种子没有配置角色，只用于办事。生产环境需启用 `prod` profile，并通过 `JWT_SECRET` 注入至少 64 字节的 JWT 签名密钥。

## PostgreSQL 并行路径（#639 T01）

PostgreSQL 路径与现有 MySQL 栈并行存在，不修改 MySQL 编排、迁移脚本与数据卷。独立编排 `compose.pg.yaml` 使用项目名 `lingshu-oa-pg`、独立卷（`postgres-data` / `pg-redis-data` / `pg-minio-data` / `pg-process-definitions` 均带项目前缀）与错开的默认宿主端口（PG `5433`、Redis `6380`、MinIO `9010/9011`、Server `8801`、Client `9531`）：

```sh
docker compose -f compose.pg.yaml up -d --build --wait
# 只用基础路径（不含 demo 种子）：PG_PROFILES_ACTIVE=dev,pg docker compose -f compose.pg.yaml up -d --build --wait
docker compose -f compose.pg.yaml down --volumes --remove-orphans
```

- 后端 profile：`pg`（`application-pg.yml`，覆盖数据源为 PG、Flyway 位置为 `classpath:db/pg-migration`）与 `pg-demo`（`application-pg-demo.yml`，追加 `classpath:db/pg-demo-migration`）；默认激活 `dev,demo,pg,pg-demo`。MySQL 的 `application-demo.yml` 与 `db/demo-migration` 保持不动。
- PG 基线为 `db/pg-migration/V1__baseline_schema_and_seed.sql`：由现有最终结构（64 张业务表 + 索引/约束 + 基础种子）转写为纯 PostgreSQL 方言，含 `vector` / `pg_trgm` / `pg_stat_statements` 三个扩展；会话时区由 Hikari `connection-init-sql` 钉为 `Asia/Shanghai`，容器 `timezone` 同为 `Asia/Shanghai`。
- 本地直连 PG（不经 Compose）时用 profile `dev,pg`（演示再加 `demo,pg-demo`）并设置 `SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5433/lingshu_oa`、用户名/密码 `lingshu`/`lingshu`；Flyway 在空库执行 V1，Flowable 自动创建 `ACT_*`/`FLW_*` 引擎表，演示 seeder 幂等重锚。
- 真实数据库迁移验证：`make db-verify` 或 `npx nx run server:db-verify`（原生命令 `mvn -B -ntp -pl lingshu-oa-server -am test -Dtest=PostgresBaselineDbVerification -Dsurefire.failIfNoSpecifiedTests=false`，在 `server/` 目录执行）。需要 Docker：用 Testcontainers 起带 pgvector 的临时 PostgreSQL 与全新 MySQL 8.4 对照基线，不触碰任何本地库/卷。复用容器基座为 `com.lautung.lingshu.oa.support.PostgresTestDatabase`。
- 真实 PostgreSQL HTTP 合同与并发验证：`make db-integration` 或 `npx nx run server:db-integration`（原生命令 `mvn -B -ntp -pl lingshu-oa-server -am test -Dtest='Postgres*DbIntegration' -Dsurefire.failIfNoSpecifiedTests=false`，在 `server/` 目录执行）。需要 Docker，复用同一 Testcontainers 单例容器：每个测试类在 `@PostgresDbIntegrationTest` 下经 `PostgresDbIntegrationSupport.registerDatabase` 建独立空库并应用 PG V1 基线，跑真实 HTTP 合同与并发写入；新测试类按 `Postgres*DbIntegration` 命名自动纳入。附件域测试另按随机端口启动真实 MinIO（`bitnamilegacy/minio:2025.7.23-debian-12-r5`）。既有 H2 合同测试保持不动。

## 本地 Node 版本

仓库基线是 Node `22.24.0`（`web/package.json` 的 `engines.node: ^22.24.0`，CI workflow 与 `web/Dockerfile` 同源；一致性规则见 `../agents/testing.md` 的「Node 版本三处必须一致」）。仓库根有 `.nvmrc`。本机默认 `node` 若高于基线（例如 24.x），`npm` 只会打印 `EBADENGINE` 警告、与 CI 行为分叉；跑 `npm --prefix web …` / `./scripts/verify.sh` 前先切到 22.24.0：有 nvm 时 `nvm use`，没有时下载官方 `node-v22.24.0-<os>-<arch>` 二进制并把其 `bin` 放到 `PATH` 前面（`export PATH=/path/to/node-v22.24.0-…/bin:$PATH`）。
