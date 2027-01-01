# 旧 MySQL 8.4 性能基线归档（#639 review）

本目录保存 PostgreSQL 迁移前（`486d0d51`）的 `perf/ops` 脚本原文，作为 T07 §9 手工 MySQL 基线对比的
**可复跑资产**。脚本内容逐字取自 `git show 486d0d51:perf/ops/<file>`：

- `snapshot.sh`：`mysqldump` + `process-definitions` / `minio-data` 卷 tar 到 `perf/snapshot/`
- `restore.sh`：校验快照 → `down -v` → 恢复卷 → 起 `mysql` 导入 dump → 开慢 SQL → 起全栈
- `row-counts.sh`：通过 `mysql` 容器统计 `oa_process` / `ACT_*` 行数
- `collect.sh`：从 `mysql` 容器取慢 SQL / GC / 行数；`observe.sh`：`docker stats` CSV 采样
- `round.sh`：一档执行器（restore → observe → k6 → **当档**取证 → 恢复 client/override）

## 与活跃 PostgreSQL 资产的隔离

- 活跃脚本在 `perf/ops/*.sh`（`pg_dump` / `psql` / `POSTGRES_PASSWORD`），`perf/project.json` 的
  `smoke` / `snapshot` / `restore` 只指向活跃脚本。
- `check:perf-ops`（`scripts/perf-ops-selftest.mjs`）只复制并自测活跃文件清单，不递归扫描本目录；
  `check:shell` 只检查 `perf/ops` 顶层文件；归档目录不参与 Nx `perf:*` 目标，也不被 `test-round.sh` 引用。
- 本目录脚本只适用于旧 MySQL 8.4 编排（`486d0d51:compose.yaml` 的
  `mysql:8.4@sha256:40cbe63f35f4ebcf8261d4bf3eceabce8a7d0043fef38b36315206a0c91a60ea`、旧 MySQL jar、
  `MYSQL_ROOT_PASSWORD`），**不要与当前 PostgreSQL `compose.yaml` 混用**。

## 可复跑流程（同环境复现 T07 §9）

1. 取旧 MySQL 链路源码到独立目录（不需要切当前工作区）：`git archive 486d0d51 | tar -x -C /tmp/legacy-oa-mysql-baseline`。
   该树的 `compose.yaml` 即旧 MySQL 编排；用该树构建旧 MySQL jar（`mvn -DskipTests package`，与 T07 §9 的
   `486d0d51` 应用一致）。
2. `perf/seed.mjs`、`perf/mixed.js`、`perf/attachment.js` 与 `486d0d51` 逐字一致（`git diff 486d0d51 HEAD -- perf/seed.mjs perf/mixed.js perf/attachment.js` 为空），
   可直接沿用；把本目录脚本复制到旧树 `perf/ops/`（或直接使用旧树自带同文脚本）：
   `cp perf/ops/archive-mysql/*.sh /tmp/legacy-oa-mysql-baseline/perf/ops/`。
3. 在旧树根目录按旧链路起栈并跑同一负载（k6 镜像、`HIKARI_MAXIMUM_POOL_SIZE=25`、`TIER=smoke` 暖机后
   `TIER=baseline`、慢 SQL `long_query_time=0.1`、`observe.sh` 采样）：

   ```sh
   cd /tmp/legacy-oa-mysql-baseline
   docker compose down --volumes --remove-orphans
   docker compose up -d --no-build --wait          # 使用 486d0d51 编排 + 旧 MySQL 应用镜像
   ./scripts/compose-baseline-check.sh
   TARGET=10000 FINISHED=4000 CONCURRENCY=20 node perf/seed.mjs
   perf/ops/snapshot.sh
   perf/ops/round.sh smoke smoke
   perf/ops/round.sh baseline baseline             # 产物在 perf/results/
   ```

4. 记录结果与 `docs/testing/pg-migration-p0-acceptance.md` §9 的 PostgreSQL 轮次对照（§9/§10 已引用本归档入口）；
   原始 k6 / stats / 慢日志只留本机 `perf/results/`（不入仓）。

> 注：归档脚本内部按旧树根目录布局调用 `perf/ops/restore.sh`、`perf/ops/row-counts.sh` 等，因此必须在旧树根
> 运行（或把整个归档目录复制到旧树 `perf/ops/`），不要直接从当前工作区调用本目录下的脚本。
