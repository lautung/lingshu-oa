# MySQL 历史迁移与旧版恢复材料（#639 / #646）

本目录保存 OA 从 MySQL 8.4 切换到 PostgreSQL 后的**只读历史材料**。它们不在生产
classpath、不参与生产 Flyway 迁移，也不由默认构建/部署脚本加载；仅用于审计、对照与
旧版回滚参考。

## 当前 canonical 迁移位置

- 生产基线：`server/lingshu-oa-server/src/main/resources/db/migration/V1__baseline_schema_and_seed.sql`
  （PostgreSQL + pgvector/pg_trgm/pg_stat_statements，由 MySQL 历史 V1..V179 最终结构转写）。
- 演示迁移：`server/lingshu-oa-server/src/main/resources/db/demo-migration/`（PostgreSQL 方言，
  demo profile 追加）。
- 后续普通迁移从 **V2** 起，只维护 PostgreSQL 方言；演示迁移继续使用 **V100+** 版本段并与主
  history 错位，规则见 `docs/development/local-dev.md` 与 `docs/agents/testing.md`。

## 旧 MySQL 迁移材料的位置

旧 MySQL 迁移源码（33 个 SQL 迁移、41 个 Java 迁移 + `MigrationSchemaSupport`、24 个
`db/seed/*.sql`、8 个 demo SQL）已移出生产类路径，降级为 **test-only 的 H2 合同测试历史
schema 来源**：

- `server/lingshu-oa-server/src/test/resources/db/h2migration/`（原 `db/migration/*.sql`）
- `server/lingshu-oa-server/src/test/resources/db/h2demomigration/`（原 `db/demo-migration/*.sql`）
- `server/lingshu-oa-server/src/test/resources/db/seed/`（原 `db/seed/*.sql`）
- `server/lingshu-oa-server/src/test/java/db/h2migration/`（原 `src/main/java/db/migration/*.java`，
  包名 `db.migration` → `db.h2migration`）

H2 合同测试通过 `application-test.yml` 的 `spring.flyway.locations: classpath:db/h2migration`
（及演示测试显式 `classpath:db/h2demomigration`）加载这些材料；真实 PostgreSQL 集成测试
（`make db-integration` / `make db-verify`）逐步替代 H2 模拟，新增测试不再扩展这套历史迁移。
MySQL JDBC 驱动（`mysql-connector-j`）、`flyway-mysql` 与 MySQL Testcontainers 依赖已移除。

## 旧版 Compose / 镜像回滚参考

- 切换前最后一个 MySQL 编排提交：`b948803d`（T05 合并 tip）。需要回滚到旧版时，从发布
  tag 或该提交取出当时的 `compose.yaml` / `compose.prod.yaml` / `.env.example`，不要与当前
  PostgreSQL 编排混用。
- 旧 MySQL 基础镜像（已从当前编排移除）：`mysql:8.4@sha256:40cbe63f35f4ebcf8261d4bf3eceabce8a7d0043fef38b36315206a0c91a60ea`。
- 旧数据卷名为 `<项目名>_mysql-data`（演示栈默认 `<目录名>_mysql-data`，生产为
  `lingshu-oa-prod_mysql-data`）。**新编排不再声明或挂载 `mysql-data`，`docker compose down --volumes`
  不会删除宿主机上的旧 MySQL 卷**；切换与演练不得执行针对旧项目和旧卷的 `down --volumes`
  或 `docker volume rm`。旧卷的备份、保留与恢复由运维人工确认，MySQL 历史数据不在本次切换
  的自动迁移/删除范围内。
- 旧的 Flowable 8 MySQL 切库脚本与清单归档在 `server/sql/archive-mysql/flowable8-cutover/`
  （原 `flowable8-cutover.{sh,sql,md}`）；它们只适用于 MySQL 8.4 的旧引擎表切换，PostgreSQL
  环境由 Flowable 8 直接建表，不再提供 `check:cutover` 目标。
