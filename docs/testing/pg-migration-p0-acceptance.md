# PostgreSQL 迁移 P0 验收报告（#639 / #647）

- 规格：[OA 全项目迁移至 PostgreSQL 与 pgvector（P0）#639](https://github.com/lautung/lingshu-oa/issues/639)
- 验收票：[#639 T07 恢复演练、回归及迁库验收 #647](https://github.com/lautung/lingshu-oa/issues/647)
- 日期：2027-01-01
- 被测基线：集成分支 `feat/pg-migration-639`（T06 合并 tip `250716e1`）+ 本票验收修复提交
- 执行环境：本机 macOS arm64（Apple M1 Pro，10 vCPU / 32 GB）+ Docker Desktop 29.9.2 / Compose v5.6.1（给 Docker VM 10 vCPU / 8 GB）；JDK 21.0.12、Maven 3.9.16、Node `22.24.0`（宿主机默认 Node 24.18.1，本票使用项目固定版本 v22.24.0 执行前端/真栈/安全脚本）。
- 一句话结论：**迁移/功能/数据/安全/回归/恢复演练验收通过**：空库启动、种子登录与权限、Flowable 8 引擎、全部业务域、事务隔离/行锁/并发/幂等、数据库+对象存储+流程定义备份恢复、旧 MySQL 栈回滚演练、全量 verify、真栈回归、安全套件（76 定向 + 22 浏览器 + 存储型 XSS + ZAP 被动）与发布构建均已实跑取证；发现并修复 1 个真实 PostgreSQL 时间过滤兼容缺陷、1 个假绿合同断言、1 个真栈 e2e 竞态与若干安全/恢复脚本缺陷。**性能不做绝对通过或无回退声明**：仅在同环境、同数据、同负载单轮对比下 PostgreSQL 相对 MySQL 吞吐不退化、整体与 findPending 延迟更低；两栈均未达绝对阈值（findPending p95≤500ms），且存在 PG 慢 SQL ≥100ms 30 条 vs MySQL 0 条、PG 服务端 CPU/内存更高、MySQL 侧为旧代码 `486d0d51` 与单机单轮等遗留风险/对比局限，详见 §9/§10。原始 MySQL 卷全程只读复制、内容摘要前后一致，未操作生产。

## 1. 范围与方法

| 项目 | 取值 |
| --- | --- |
| 目标产品 | `web/`（Vite 8 生产构建 + nginx unprivileged）+ `server/`（Spring Boot 4.2.1、JDK 21、Flowable 8.0.0） |
| 数据库 | PostgreSQL 16 + `pgvector/pgvector:0.8.1-pg16@sha256:33198da…`（含 pgvector、pg_trgm、pg_stat_statements）；旧栈 MySQL 8.4（`mysql:8.4@sha256:40cbe63…`） |
| 栈编排 | 演示栈 `compose.yaml`（postgres/redis/minio/minio-init/lingshu-oa-server/client）；隔离项目名与端口，全新卷 |
| 生产操作 | **无**。所有演练与压测仅在本地 Docker 隔离项目执行；未连接任何生产环境 |
| 镜像构建差异 | 本机 Docker 构建阶段无法访问外网 Maven/npm（T06 已实测），本次以宿主机 `mvn -DskipTests package` 与 `npm run build:prod:vite` 产物覆盖既有本地运行时镜像（`eclipse-temurin:21-jre` / `nginxinc/nginx-unprivileged` 层）构造临时演练镜像；MySQL 旧栈以 `486d0d51` 本地编译的旧 jar 覆盖旧运行时镜像。CI/发布仍走仓库 Dockerfile 与 Buildx 构建，本票未构建/推送发布镜像 |
| 数据量 | 恢复/回滚演练为演示种子 + API 造数；性能对比两套栈均全新卷 + `perf/seed.mjs`（`TARGET=10000 FINISHED=4000`，110 个附件） |

原始 MySQL 卷（旧项目前缀的 `mysql-data`、`minio-data`、`process-definitions` 等卷，以及另一 Go 项目的 `go-admin-pro_mysql-data`）**未被挂载写入、未被删除**；全部演练使用只读源复制到独立项目卷。生产不在本次范围。

## 2. 验收结论对照

| 验收项（#647 + #639 P0） | 结论 | 证据 / 计数 |
| --- | --- | --- |
| 空库启动、种子账号登录、权限与菜单 | 通过 | 全新卷起栈：baseline check **26/0**，demo smoke OK；`admin/user/alice/bob/carol` 5/5 登录；`make db-verify` **7/7**（含 V2 用户角色唯一约束与 V3 兼容口径索引校验）；API 套件权限矩阵 138/138 |
| Flowable 8 引擎、全业务域、并发/行锁/幂等 | 通过 | `make db-integration` **85/85**（含大小写不敏感搜索 2 条、角色/部门并发与锁序 4 条、评审兼容口径回归 5 条；覆盖 Flowable 引擎、审批并发 11 条、考勤/报销/人事/日程/公告/知识库/附件/权限）；真栈 API **138/138** + 功能 **60/60** |
| 数据库和对象存储备份恢复 | 通过（并修复手册缺陷） | 隔离栈实跑：PG `pg_dump` + MinIO `mc mirror` + `process-definitions` 卷 tar；销毁卷重建后恢复；20 张关键表行数前后一致、health UP、baseline 26/0、smoke OK、Flowable 历史/自定义审批可查、附件下载 SHA256 一致、恢复后可新发起审批 |
| 旧镜像配套旧数据回滚，保留 MySQL 原始数据 | 通过 | 旧镜像 V150 + 旧数据副本、旧提交 `486d0d51` 旧栈 + 旧数据副本均启动健康、5/5 登录、Flowable/业务数据可读；原卷内容摘要前后一致（见 §4） |
| 发现真实业务数据须另定迁移方案 | 本地无真实业务数据 | 旧 MySQL 数据卷（`mysql-data`）为开发/测试数据（92 用户中 87 为 `api*`/`stkmxh*` 测试账号或已软删、160 条审批均为演示/测试标题、日期集中在 2026-12-10~11）；`go-admin-pro_mysql-data` 为另一 Go 项目 22 个 `go_admin_pro_test*` 测试库。保留原卷；若未来出现真实业务数据，另立迁移方案（backlog #666） |
| 全量验证 | 通过 | `TZ=Asia/Shanghai ./scripts/verify.sh` **37/37 tasks** 绿，6m52s（详见 §5） |
| 真栈回归 | 通过 | `ci-stack`（干净起栈 + API 单轮 + 功能）3m53s，API **138/138**、功能 **60/60**；`compat-static` 2m12s，**358 passed / 144 skipped / 0 failed** |
| 安全套件 | 通过 | 定向 **76/76**；浏览器安全用例 **22/22**（含存储型 XSS）；ZAP 2.17.0 被动 baseline **0 High / 7 Medium / 4 Low / 5 Info**（全部为既有接受项/观察项）；详见 §7 |
| 发布构建 | 通过 | `make release-build` **exit 0**，9.0s；jar 95MB / dist 生成（校验和见 §5.3） |
| 同数据同负载性能对比 | 仅相对不退化；绝对阈值未达标（两栈共有），不声明性能绝对通过或无回退 | 同机同数据（10k 实例）同 k6（2.3.0）混合负载，实测吞吐/延迟/慢 SQL/CPU/内存；PG 吞吐 90.6 req/s vs MySQL 83.3 req/s（两次 MySQL 正式轮 52.1–83.3），findPending p95 两栈均未达 500ms 阈值（PG 798.8ms / MySQL 1041.3ms）；PG 慢 SQL ≥100ms 30 条 vs MySQL 0 条，PG 服务端 CPU/内存更高，MySQL 为旧代码 `486d0d51`、单机单轮；遗留风险见 §9/§10 |
| 不操作生产 | 符合 | 未连接生产、未操作生产 |

## 3. 备份恢复演练（隔离栈）

### 3.1 演练步骤与命令

使用独立项目 `lingshu-it-t07-restore`（端口 25432/26379/29000/29001/28800/29530，独立子网）从全新卷起栈：

```bash
# 0. 起隔离栈（镜像由当前 tip jar/dist 覆盖本地运行时层后 tag 为 <project>-<service>）
docker compose -p lingshu-it-t07-restore up -d --no-build --wait
./scripts/compose-baseline-check.sh          # 26/0
node scripts/compose-demo-smoke.mjs          # demo OK
# 通过 API 造数：alice 上传附件→发起审批→bob 通过；产出标记 processId=4 / attachmentId=2

# 1. 备份（按修正后的 docs/deployment/production.md，隔离项目替换 -f compose.prod.yaml 为 -p）
mkdir -p backup/minio backup/process-definitions
docker compose -p lingshu-it-t07-restore exec -T postgres \
  sh -c 'exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --format=plain --no-owner --no-privileges --clean --if-exists' \
  | gzip > backup/backup.sql.gz
docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp --network lingshu-it-t07-restore_default \
  --env-file backup.env -v "$PWD/backup/minio:/backup" --entrypoint /bin/sh \
  bitnamilegacy/minio-client:2025.7.21-debian-12-r3@sha256:73bd39f7899a0cef12b8dd5df13aa93a3ed1aaa44236542442e9ac76819ac158 \
  -c '/opt/bitnami/minio-client/bin/mc alias set src http://minio:9000 "$S3_ACCESS_KEY" "$S3_SECRET_KEY" \
      && exec /opt/bitnami/minio-client/bin/mc mirror --overwrite "src/$S3_BUCKET" /backup'
docker run --rm -v lingshu-it-t07-restore_process-definitions:/src:ro \
  -v "$PWD/backup/process-definitions:/backup" --entrypoint tar \
  nginx:alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8 \
  czf /backup/process-definitions.tgz -C /src .

# 2. 销毁本项目全部数据卷并重建数据服务
docker compose -p lingshu-it-t07-restore down --volumes --remove-orphans
docker compose -p lingshu-it-t07-restore up -d --no-build --wait postgres redis minio minio-init

# 3. 恢复数据库、对象存储、流程定义归档
gunzip -c backup/backup.sql.gz | docker compose -p lingshu-it-t07-restore exec -T postgres \
  sh -c 'exec psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp --network lingshu-it-t07-restore_default \
  --env-file backup.env -v "$PWD/backup/minio:/backup" --entrypoint /bin/sh \
  bitnamilegacy/minio-client:2025.7.21-debian-12-r3@sha256:73bd39f7899a0cef12b8dd5df13aa93a3ed1aaa44236542442e9ac76819ac158 \
  -c '/opt/bitnami/minio-client/bin/mc alias set src http://minio:9000 "$S3_ACCESS_KEY" "$S3_SECRET_KEY" \
      && exec /opt/bitnami/minio-client/bin/mc mirror --overwrite /backup "src/$S3_BUCKET"'
docker volume create lingshu-it-t07-restore_process-definitions
docker run --rm -v lingshu-it-t07-restore_process-definitions:/dst \
  -v "$PWD/backup/process-definitions:/backup:ro" --entrypoint sh \
  nginx:alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8 \
  -c 'tar xzf /backup/process-definitions.tgz -C /dst'

# 4. 起全栈并验收
docker compose -p lingshu-it-t07-restore up -d --no-build --wait
./scripts/compose-baseline-check.sh && node scripts/compose-demo-smoke.mjs
```

### 3.2 耗时与校验结果

| 阶段 | 实测耗时 |
| --- | --- |
| 全新卷起栈 | 18 s |
| 备份（pg_dump / MinIO mirror / process-definitions tar） | 各 < 1 s（数据量小：dump 38 KB gz、minio 2 对象 104 B、流程定义 13 个 zip） |
| `down --volumes --remove-orphans` | 1 s |
| 重建数据服务（postgres/redis/minio/minio-init） | 6 s |
| 恢复数据库 / 恢复对象 / 恢复流程定义 | < 1 s / < 1 s / 1 s |
| 恢复全栈并等健康 | 12 s |
| **恢复合计（down → 全栈健康）** | **20 s** |

验收实跑结果（`OUT` 原始日志在 `/tmp/t07-evidence/restore2-*.txt`）：

- **健康与冒烟**：`/actuator/health` `UP`；`compose-baseline-check.sh` **26 通过 / 0 失败**；`compose-demo-smoke.mjs` 输出 `Bob pending=2, ended=2, Carol copied=3, attachments=2`。
- **关键表行数前后完全一致**（`diff` 无差异）：`sys_user=5`、`oa_process=4`、`oa_process_record=6`、`oa_process_cc=3`、`oa_process_template_publication=7`、`oa_attachment=2`、`ACT_RU_TASK=2`、`ACT_RU_EXECUTION=4`、`ACT_HI_PROCINST=4`、`ACT_HI_TASKINST=4`、`ACT_HI_ACTINST=16`、`ACT_GE_BYTEARRAY=23`、`attendance_leave=0`、`expense_claim=4`、`hr_employee=4`、`kb_doc=6`、`oa_notice=0`、`schedule_event=2`、`oa_process_template=9`、`sys_menu=125`。
- **Flowable 与自定义业务数据**：`ACT_HI_PROCINST` 中自定义审批 `business_key_=4` 及其历史任务保留；自定义审批标记 `T07恢复演练2-1798804700` 可通过已发起/已办/详情/附件接口读回；附件 `t07-restore-1798804700099.txt`（57 B，SHA256 `c314b9f2…`）从 MinIO 下载内容一致。
- **对象存储与流程定义**：MinIO 恢复后 2 个对象路径/大小与备份前一致；`process-definitions` 13 个 zip 校验和前后一致、属主保持 `999`；恢复后 `findStartable` 返回 **1 组 1 个可发起模板**，并成功**新发起**审批 `processId=5` + 附件 `attachmentId=3`（59 B，SHA256 `5a3afd99…`）并下载验真。
- **种子账号**：`admin/user/alice/bob/carol` 5/5 登录成功。

### 3.3 演练暴露并修复的手册缺陷

首次只按原 `production.md` 备份数据库与 MinIO 后，出现两个真实问题，均已在 `docs/deployment/production.md`（commit `aed2457b`）修复并重跑通过：

1. **MinIO 备份命令静默跳过 mirror**：原命令为 `sh -c 'exec mc alias set ... && exec mc mirror ...'`，`exec` 在第一段就替换了 shell，`&&` 后的 `mirror` 从未执行，备份目录为空却以 0 退出。改为仅末尾 `exec`，并补 `--user "$(id -u):$(id -g)" -e HOME=/tmp`（minio-client 镜像默认 uid 1001，Linux 上普通用户创建的 bind 目录对它不可写）及三项备份验收口径（gzip/dump 完成标记、对象文件非空、tgz 可读）。
2. **缺少对象存储恢复命令与整栈恢复顺序**：原文档只给了数据库恢复；补上 `mc mirror --overwrite /backup "src/$S3_BUCKET"` 恢复命令与 `down --volumes → 起数据服务 → 恢复 DB/对象 → 起全栈` 的整栈恢复步骤。
3. **流程定义卷未纳入备份**：只恢复数据库与 MinIO 时，恢复后 `findStartable` 返回空（数据库 publication 记录存在但 zip 产物丢失，`DemoApprovalPublisher` 不再重写）——模板不可发起。已将 `process-definitions` 卷 tar 备份/恢复加入生产手册，并验证通过。
4. **旧 MinIO 卷属主修正命令失败**：镜像默认用户为 1001，`--entrypoint chown` 无法修改 root 属主文件（Operation not permitted）。`production.md` 与 `compose-demo.md` 的 chown 命令补 `--user 0:0`（在副本卷实测成功后采用）。
5. 顺带订正文档过时的 Spring Boot 版本（4.1.0 → 4.2.1：`local-dev.md`、`compose-demo.md`、`README.md`、`CONTRIBUTING.md`）。

## 4. 旧镜像 + 旧数据回滚演练与 MySQL 原始数据核查

### 4.1 旧数据性质（只读副本核查）

使用只读源复制到临时卷后在隔离容器查询（原卷只读挂载，不改原卷）：

| 卷 | 规模/内容 | 判定 |
| --- | --- | --- |
| 旧 MySQL 数据卷（`mysql-data`） | 234.4 MB；Flyway 版本范围 1..150（共 53 条迁移，最新 `150 demo kb seed`），102 张表；`sys_user=92`（5 个种子账号 + 12 个 `api*` 测试账号 + 4 个 `stkmxh*` 测试账号 + 71 个软删空用户名）；`oa_process=160`（全部为“艾丽丝发起演示请假/报销/会议室/考勤…”或“管理员发起演示离职/调岗…”等演示/测试数据，创建时间集中于 2026-12-10~11）；`ACT_RU_TASK=81`、`ACT_HI_PROCINST=160`、`oa_attachment=184` | **开发/测试数据**，无真实业务数据；未向新库搬迁 |
| `go-admin-pro_mysql-data` | 1.0 GB；22 个 `go_admin_pro_test*` 库 ×132 张表（`bpm_*`/`crm_*`/`erp_*` 等）+ 空 `go_admin_pro` 库；属于另一 Go 管理端项目的测试库克隆 | **其他项目测试数据**，非 OA 业务数据 |

结论：本地未发现需要保护的 OA 真实业务数据；不触发「另定迁移方案」。原卷仍完整保留，禁止删除；若后续发现真实业务数据，须按 #666 另定迁移方案并保持旧库只读。

### 4.2 原始 MySQL 卷未修改证据

演练前后对原卷做只读全文件 SHA256 摘要与 `docker volume inspect` 比对：

| 卷 | 演练前摘要 | 演练后摘要 | 结论 |
| --- | --- | --- | --- |
| 旧 MySQL 数据卷（`mysql-data`） | `a41f29e5974591b3445916f4c7a2fd2d20e7b1e174dfa47475185b2f261a2c8d` | 相同 | 未修改 |
| `go-admin-pro_mysql-data` | `11a3d996fa89e20e5d8ce86324485f5393fef422dc392d89e268d70be1405abd` | 相同 | 未修改 |

`inspect` JSON 前后一致；旧项目的 `minio-data`、`process-definitions`、`redis-data` 卷保持原位；所有演练卷均为独立前缀（`lingshu-it-t07-rollbacka_*` / `rollbackb_*`），演练后已清理。旧数据复制卷摘要与原始摘要一致（`a41f29e5…`）。

### 4.3 回滚演练 A：旧镜像 V150 + 旧数据 V150（配套版本）

- 旧版编排：`git show 486d0d51:compose.yaml` 写到临时目录（不使用 git checkout）；`486d0d51` 与 `b948803d` 的 compose/compose.prod/.env.example 完全一致。
- 旧版应用镜像：使用本机旧镜像（旧项目前缀的 `lingshu-oa-server:latest`，2026-12-11 构建的 MySQL 时代 jar，内含 `mysql-connector-j`、无 PostgreSQL 驱动，Flyway 最大 V150），与旧数据 V150 配套。旧客户端镜像（旧项目前缀的 `client:latest`）是 #535 之前监听 80 端口的旧版，不匹配 `486d0d51` 编排的 8080 端口；因此用 `486d0d51` 的 web 源码构建了临时客户端镜像（监听 8080），验证客户端登录页与接口。
- 数据：从原卷只读复制 `mysql-data`、`minio-data`、`process-definitions` 到 `lingshu-it-t07-rollbacka_*`；复制的 `minio-data` 沿 #535 说明需 `chown -R 1001:0`（使用 `--user 0:0` 对副本执行，原件未动）。
- 结果（项目 `lingshu-it-t07-rollbacka`，端口 23306/26800/27530）：`up --no-build --wait` 18 s；`/actuator/health` UP；客户端 `/login` HTTP 200；5 个种子账号 5/5 登录；Flyway 校验 53 条迁移、当前 V150 无需迁移（日志 `Schema lingshu_oa is up to date`）；102 表、`sys_user=92`、`oa_process=160`、`ACT_RU_TASK=81`、`ACT_HI_PROCINST=160`、`publication=12`；可发起模板 6 个；Bob 待办/已办 81/71、Carol 抄送 87；附件下载 `sec-expense.invoice.txt`（44 B）成功。

### 4.4 回滚演练 B：旧提交 486d0d51 应用 + 旧数据副本（旧代码向前迁移）

- 在临时目录用 `git archive 486d0d51 server` 编译旧 MySQL jar（`mvn -DskipTests package`）并构造临时镜像 `t07-old-server-486:local`；数据从原卷再次只读复制到 `lingshu-it-t07-rollbackb_*`。
- 结果（项目 `lingshu-it-t07-rollbackb`，端口 23307/26801/27531）：`up --no-build --wait` 17 s；健康 UP；客户端登录页 200；Flyway 在**副本**上成功应用 29 个旧 MySQL 迁移（V151→V179，共 82 条），表数 102→110；`sys_user=92`、`oa_process=160`、`ACT_RU_TASK=81`、`ACT_HI_PROCINST=160` 数据保持；5/5 种子登录；可发起模板 1 个；Bob 81/71、Carol 87。

### 4.5 回滚边界与保留材料

- 回滚必须**应用与数据版本匹配**：旧版 `compose.yaml` 与旧版镜像来自 git 历史（`486d0d51` / 切换前最后一个 MySQL 编排提交 `b948803d` / 旧发布 tag），不能与当前 PostgreSQL 编排混用。
- 旧编排、旧镜像（`mysql:8.4@sha256:40cbe63…`）、旧数据卷与原卷保留；旧迁移、旧 Flowable 8 切库脚本归档在 `server/sql/archive-mysql/`（说明见 [archive-mysql/README.md](../../server/sql/archive-mysql/README.md)）。新编排 `down --volumes` 不会删除旧 MySQL 卷（本次演练已复核）。
- 生产回滚流程见 `docs/deployment/production.md`「从 MySQL 版本回滚」；不要把 PostgreSQL 数据混入旧 MySQL 卷，也不要对旧项目执行 `down --volumes`。

## 5. 全量验证与真实数据库测试

### 5.1 全量验证（`TZ=Asia/Shanghai ./scripts/verify.sh`）

- **首次全量红**：`server:verify` 仅 1/1214 失败——`RuntimeIdentifierContractTest.devProfileUsesTheLingshuDatabaseAndBucket` 仍断言 `url.contains("/lingshu_oa?")`（MySQL URL 查询串），而 T06 已把 `application-dev.yml` 改为 `jdbc:postgresql://localhost:5432/lingshu_oa`。修复断言为 PostgreSQL URL 正则（commit `557b8d35`），定向测试 3/3 过。
- **最终全量绿**：`37 tasks: 37 succeeded`，exit 0，耗时 **6m52s**（Nx `run-many -t verify -p web,server`，`TZ=Asia/Shanghai`，Node `22.24.0`）。
  - 前端：`verify:static`（lint/typecheck/format + docs/legacy/shell/v-html/tokens/contracts/test-tooling/env/container/self/security-report/zap/test-round/branch-prune/perf-ops/perf-mixed/local-scripts/bench/affected/bootstrap/stack/frontend/ci-workflows/ci-affected/release-artifacts/nx-cache/nx/version）全通过；Vitest 单位测试 **161 文件 / 2077 用例**通过（同代码本地实跑计数）。
  - 服务端：`mvn -B -ntp verify` 全 Reactor 通过；`lingshu-oa-server` **1214** 用例 + 上游模块 **1020** 用例 = **2234** 用例，0 failures / 0 errors / 0 skipped。

### 5.2 真实 PostgreSQL 基线与集成（Testcontainers）

| 命令 | 结果 | 说明 |
| --- | --- | --- |
| `make db-verify` | **7/7** 通过 | 真实 PostgreSQL + pgvector 空库执行 V1 基线 + V2 `sys_user_role(user_id, role_id)` 唯一约束 + V3 兼容口径（用户名表达式唯一索引与 NULLS LAST 匹配索引）：Flyway 当前版本 `3`（3 条迁移），64 张业务表、种子、幂等、identity、生成列、demo 路径 12 条迁移（当前版本 `159`）、`vector`/`pg_trgm`/`pg_stat_statements`；V2 校验重复关系被拒且物理删除后可重新授予；V3 校验大小写不同重名被拒、多个 NULL 用户名可共存 |
| `make db-integration` | **85/85** 通过 | 真实 PostgreSQL HTTP 合同与并发写入：Flowable 引擎/审批流转、权限并发、考勤/报销/人事/日程/公告/知识库/附件（真实 MinIO）、审批并发 11 条、行锁/幂等/回滚；含 `PostgresIdentityDbIntegration.seededAdminLogsInAndReadsBackofficeOnPostgresBaseline` 日期过滤回归；评审修复新增 `PostgresCaseInsensitiveSearchDbIntegration` 2 条（全部补齐搜索入口）与 `PostgresAuthConcurrencyDbIntegration` 4 条（交叉并发、删角色并发、部门/角色首条锁定读），合计 74 + 6 = 80；兼容口径修复新增 5 条（用户名大小写不敏感登录/查重/批读、登录/操作日志 NULL 排序、审批列表 NULL 排序与空白时间参数、公告管理 NULL 排序、考勤流水 NULL 排序），合计 85 |

评审修复轮（#667 review，ADR 0111）复跑：`make db-verify` **7/7**、`make db-integration` **85/85**、全量 `TZ=Asia/Shanghai ./scripts/verify.sh` **37/37 tasks 绿**。新增回归覆盖：审批列表/公告管理/登录与操作日志/审批账本/考勤流水/加签任务的可空时间列 `DESC NULLS LAST` 排序与分页、`LOWER(username)` 表达式唯一索引（登录/查重/批读大小写不敏感，数据库兜底拒绝大小写重名，多个 NULL 用户名可共存）、`ProcessQueryVo` 空白时间参数按未传处理。审批列表/公告/日志分页索引改为 `(…, create_time DESC NULLS LAST, id DESC)`，EXPLAIN 实测 20 万行全量排序约 20ms → 索引扫描 <0.1ms。

### 5.3 发布构建（`make release-build`）

- 结果：**exit 0**，9.0 s（Nx `web:typecheck`、`web:build`、`server:build` 全成功；跳过缓存）。
- 产物：`server/lingshu-oa-server/target/lingshu-oa-server.jar`（95 MB，SHA256 `8e919d442bf497ee0f54a64e7d6342e3ce0a25762a646eab1eb74f66e64f8085`）；`web/dist/index.html`（595 B，SHA256 `57595a4de1dd58b5e831a1a96fcdd264688850c7528b79283c3106a3f7026d13`）。未推送镜像、未创建 Release。

## 6. 真栈回归（`ci-stack` + `compat-static`）

按 `make regression` 等价流程在本机隔离回归栈（`STACK_PURPOSE=regression`，derived project `lingshu-reg-pg-639-t07-d49040`，端口 36750–36755）执行，`SKIP_BUILD=1` 复用按当前 tip 构造的本地镜像，`API_ROUNDS=1` 与 CI 对齐：

| 阶段 | 结果 | 耗时 |
| --- | --- | --- |
| `integration:ci-stack` 总计 | **通过** | **3m53s** |
| 干净重建 `down --volumes` + 起栈 + baseline check + demo smoke | 26 通过 / 0 失败 + smoke OK | 1 + 17 + 2 + 1 s |
| API 套件（`web/tests/api`，1 轮） | **138/138** 通过（0 skipped / 0 unexpected / 0 flaky） | 31 s |
| 功能套件（`web/tests/e2e-stack`，真实浏览器 + nginx 生产构建） | **60/60** 通过 | 181 s |
| `integration:compat-static` 总计 | **通过** | **2m12s** |
| `build:prod` + 静态兼容矩阵（Chromium/WebKit 桌面/手机 + 1440） | **358 passed / 144 skipped / 0 failed**（跳过为既定视口设计） | 5 + 126 s |

回归过程中发现并修复的问题（均有红→绿证据）：

1. **真实 PostgreSQL 时间范围过滤缺陷（生产代码）**：API 用例 `G 登录日志 G3` 首次在 PG 真栈失败——`sysLoginLog` 用 `createTimeBegin/End` 字符串参数与 `timestamp` 列比较，PostgreSQL 报 `operator does not exist: timestamp without time zone >= character varying`（MySQL/H2 隐式转换掩盖）。统一新增 `TimestampParam` 解析（支持 `yyyy-MM-dd` 与 `yyyy-MM-dd HH:mm:ss`），`SysLoginLogQueryVo`、`SysOperLogQueryVo`、`SysUserQueryVo` 提供 Timestamp getter，三个 Repository 改绑 JDBC `Timestamp`；commit `48c7d665`。新增 PG 集成回归守护（见 §5.2），API 138/138 复跑通过。
2. **真栈 e2e 竞态**：功能用例 W4 偶发找不到刚创建单据的行——`rowAcrossPages` 把 `el-table` 首次加载中的空态（`.el-table__empty-text`）当成加载完成提前返回 null。改为等待首行出现（空表超时后仍按空态返回），commit `c0bd098f`；W4 定向与全量功能 60/60 通过。
3. API 套件与功能套件的早期一次失败均为上述原因；最终 `ci-stack` 干净重跑全绿。

## 7. 安全套件

干净起栈后执行 `STACK_PURPOSE=integration SKIP_BUILD=1 ZAP_HOME=/tmp/t07-tools/zap/ZAP_2.17.0 ./scripts/test-round.sh ci-security`（隔离项目 `lingshu-it-pg-639-t07-d49040`，端口 22040–22045）：

| 套件 | 结果 | 耗时 |
| --- | --- | --- |
| 定向扫描 `scripts/security-scan.mjs` | **76/76 通过**（0 失败 / 0 跳过） | 333 s（含等待上传凭证 5 分钟过期） |
| ZAP 2.17.0 被动 baseline `scripts/zap-baseline.mjs` | **通过**，16 条告警：**0 High / 7 Medium / 4 Low / 5 Info** | 7 s |
| 浏览器安全用例 `web/tests/security/`（8 spec，含存储型 XSS） | **22/22 通过**（JUnit failures=0） | 11 s |

- ZAP 7 条 Medium 均为既有接受/观察项：`style-src 'unsafe-inline'`（Element Plus/过渡样式，ADR 0026 接受项，5 条）与本地静态资源 SRI 缺失（2 条观察项）；0 High。
- 存储型 XSS 覆盖审批表单、公告正文、知识文档正文（`npm run test:security` 22 条内含）；定向扫描中的 `SEC-XSS-01/02` 亦调用浏览器用例复核。
- 安全套件暴露并修复的本票/环境问题：`SEC-GATE-01` 良构体漂移（`sysUser/save` 密码 3 位不足 6 位、`processTemplate/update` 缺 `revision`）导致 2/50 返回校验 201 而非 gate 205 → 修正扫描载荷；隔离栈随机端口下直连后端用例（`API_DIRECT`、ZAP 匿名面、`security-register` 直连注册、`test-round.sh` 环境传递）仍默认 `:8800` → 统一支持 `API_ORIGIN`/`SERVER_PORT` 并由 `test-round.sh` 传递；`security-headers.spec.ts` 编辑“未发布病假”时按 #592 要求先选模板用途，且 CSP 等待忽略外部 CDN（`gw.alicdn.com`）图片偶发慢响应。相关提交 `3af810e2`、`12f8445c`、`318e28d3`；修复后 76/76 + ZAP + 22/22 单次整轮全绿。
- ZAP 首次启动在本机因 addon 自动更新检查超过脚本 120s 等待而超时一次，预置 session 缓存后正常；CI 周任务有 ZAP 缓存承载（`security.yml`）。

## 8. 安全性/回归之外的项目修复清单（本票提交）

- `aed2457b` docs(ops): 修正演练发现的恢复备份命令并补齐流程定义恢复（production/compose-demo/local-dev/README/CONTRIBUTING）
- `557b8d35` test(pg): 运行时标识合同测试对齐 PostgreSQL 默认连接串
- `48c7d665` fix(pg): 列表时间范围过滤绑定 JDBC Timestamp 兼容 PostgreSQL（+ PG 集成回归守护）
- `c0bd098f` test(e2e): 列表翻页定位等待首行加载消除空态竞态
- `3af810e2` fix(security): 修正门禁良构体、隔离栈 API 地址与模板用途选择
- `12f8445c` fix(security): 隔离栈安全套件向直连后端用例传递 API_ORIGIN
- `318e28d3` test(security): CSP 页面稳定等待忽略外部 CDN 图片避免偶发超时
- 评审修复（#667 review，ADR 0111）：可空时间列倒序统一 `DESC NULLS LAST` + V3 匹配索引；用户名大小写不敏感改为 `LOWER(username)` 表达式唯一索引；`ProcessQueryVo` 空白时间参数按未传处理；新增 6 条真实 PostgreSQL 回归（`db-verify` +1、`db-integration` +5）。

## 9. MySQL vs PostgreSQL 同环境性能对比

### 9.1 方法与参数（两套栈一致）

- **环境**：同一台本机 / 同一 Docker VM（10 vCPU、8 GB 内存），同一时间窗顺序执行（先 PG 后 MySQL），期间无其他运行栈与压测任务；演示编排均未配置资源上限。
- **应用/数据库**：PG = PostgreSQL 16 + pgvector 0.8.1 + 当前 tip 应用镜像（含本票服务端修复）；MySQL = MySQL 8.4.13 + `486d0d51`（迁移前最后一版应用代码，旧 MySQL 方言）。两栈同一 Redis 7.4、MinIO 2025.7.23、`HIKARI_MAXIMUM_POOL_SIZE=25`、演示 profile。
- **数据**：两栈均全新卷，同一 `perf/seed.mjs`、`TARGET=10000 FINISHED=4000 CONCURRENCY=20`。造数后 9 张关键表行数完全一致：`oa_process=10001`、`oa_process_record=14002`、`ACT_RU_TASK=6000`、`ACT_RU_EXECUTION=12000`、`ACT_HI_PROCINST=10001`、`ACT_HI_TASKINST=10001`、`ACT_HI_ACTINST=38005`、`ACT_GE_BYTEARRAY=26015`、`oa_attachment=111`。造数耗时 PG **44 s** vs MySQL **68 s**（MySQL 早前同配置一轮 74 s）。
- **负载**：同一 k6 资产 `perf/mixed.js`，k6 镜像 `grafana/k6:2.3.0@sha256:2dd4756e…`，负载经 `host.docker.internal:<server-port>` 直连后端（client 容器停掉）；权重为读 70%（findPending 25 / show 20 / findProcessed 10 / findStarted 5 / processTypeAll 10）、写 25%（approve 15 / startUp 10）、登录 5%。每栈先 warm-up（`TIER=smoke`：1 VU × 8 动作各 1 次）再跑正式轮（`TIER=baseline`：30 s 爬坡到 20 VU + 5 min 稳态，无 think time）；正式轮 PG 343 s / MySQL 352 s。
- **采样与取证**：`perf/ops/observe.sh` 以 `docker stats --no-stream` 约 1 Hz（实际约 3 s/次，109–110 个样本）采 CPU/内存；慢 SQL 阈值统一 **100 ms**：PG `ALTER SYSTEM SET log_min_duration_statement=100; SELECT pg_reload_conf();` 从 docker logs 按正式轮起始时间取证，并采集 `pg_stat_statements`；MySQL 设置 `slow_query_log=ON`、`long_query_time=0.1`、`log_output=FILE`、`slow_query_log_file=/var/lib/mysql/slow-my-baseline.log`，重启应用让连接池新会话继承阈值，暖机后 `FLUSH SLOW LOGS`，正式轮结束取证。
- **可复跑基线资产**：旧 MySQL 版 `perf/ops` 脚本已按 `486d0d51` 原文归档到 [`perf/ops/archive-mysql/`](../../perf/ops/archive-mysql/README.md)（含旧 compose `486d0d51` + `mysql:8.4` + 旧 jar + 同 `perf/seed.mjs`/`perf/mixed.js` 负载的复跑步骤；与活跃 PG 脚本/Nx 目标/selftest 隔离）。
- 原始结果与日志：`/tmp/t07-evidence/perf/{pg,my}-baseline.{json,console}`、`stats-{pg,my}-baseline.csv`、`pg-slow.log`、`pg-stat-statements.txt`、`my-slow.log`、`{pg,my}-counts-{seed,after}.txt`、`{pg,my}-seed-summary.json`（本机证据，不入仓）。

### 9.2 结果对比（正式轮，MySQL 取修正慢日志后的正式轮）

| 指标 | PostgreSQL | MySQL 8.4 | 相对结论 |
| --- | ---: | ---: | --- |
| 成功吞吐（scenario default） | **90.60 req/s**（31,032 请求） | **83.28 req/s**（29,258 请求） | PG **+8.8%**（MySQL 另一轮同负载为 52.1 req/s，存在主机调度波动） |
| 整体延迟 median / p95 / p99 | **64.4 / 681.4 / 823.8 ms** | **72.4 / 698.6 / 1075.3 ms** | PG 更低（p99 −23%） |
| findPending median / p95 / p99 | **533.1 / 798.8 / 902.8 ms** | **559.9 / 1041.3 / 1378.8 ms** | PG 更低，但**两栈 p95 均未达 500 ms 阈值** |
| approve p95 / p99 | 664.2 / 807.3 ms | 640.9 / 769.8 ms | 基本持平（MySQL 略低） |
| login p95 / p99 | 602.8 / 715.4 ms | 441.1 / 521.0 ms | MySQL 更低（PG 登录 CPU 开销更高） |
| 其他动作 p95（findProcessed / findStarted / show / processTypeAll / startUp） | 105.3 / 99.8 / 89.6 / 76.6 / 120.9 ms | 116.4 / 103.1 / 83.9 / 66.3 / 162.0 ms | 互有高低，均远低于各自阈值 |
| 错误率（HTTP / 业务） | 0% / 0.39%（108 条 approve 池耗尽计入，阈值 <1%） | 0% / 0.30%（107 条） | 均未超阈值 |
| k6 阈值结论 | exit 99：仅 `findPending p95≤500` 未达 | exit 99：仅 `findPending p95≤500` 未达 | 吞吐≥80 两栈均满足 |
| 服务端 CPU（均值 / 峰值，100%=1 核） | 626.4% / 730.4% | 509.0% / 628.8% | PG 服务端更吃 CPU（吞吐更高） |
| 数据库 CPU（均值 / 峰值） | 307.6% / 443.1% | 357.3% / 648.5% | PG 数据库 CPU 更低 |
| 服务端内存（均值 / 峰值） | 2331.5 / 2606.1 MiB | 1840.9 / 2232.3 MiB | PG 略高（+0.5 GiB 均量） |
| 数据库内存（均值 / 峰值） | 536.8 / 594.1 MiB | 941.6 / 945.8 MiB | PG 更低（−0.4 GiB 均量） |
| 慢 SQL（≥100 ms，slow log） | **30 条**，合计 3615.6 ms，最大 175.9 ms | **0 条**（阈值与开关已核实） | PG 有少量 >100 ms 语句；MySQL 无超过阈值语句 |
| 慢 SQL Top（PG `pg_stat_statements` 按 total_exec_time） | ACT_RU_EXECUTION+PROCDEF 查询 89,886 次 / 524,846 ms（mean 5.84 ms）；ACT_RU_TASK select 17,574 次 / 160,510 ms（9.13 ms）；ACT_RU_TASK count distinct 8,788 次 / 100,066 ms（11.39 ms）；oa_process_record count distinct 2,651 次 / 32,413 ms（12.23 ms） | 慢日志 0 条（无 ≥100 ms 语句） | PG 主要耗时集中在 Flowable ACT_RU_TASK/ACT_RU_EXECUTION 查询与 findPending 计数/列表查询 |
| 正式轮后行数（oa_process / ACT_RU_TASK / record） | 12,892 / 4,925 / 20,859 | 12,621 / 4,866 / 20,376 | 与 PG 略高吞吐一致 |

### 9.3 结论与风险

- **相对结论（限定口径）**：同机、同数据、同负载单轮下，PostgreSQL 的吞吐不低于 MySQL（90.6 vs 83.3 req/s，早前 MySQL 同负载轮更低，观测波动范围 52–83 req/s），整体 p95/p99 与 findPending p95/p99 更低，造数耗时更短（44 vs 68 s）；数据库 CPU 更低、服务端 CPU 更高，总 CPU（约 9.3 vs 8.7 核）与总内存（约 2.87 vs 2.78 GiB）接近。**该结论仅指本环境单轮的相对对比，不等于性能绝对通过或「无回退」证明**：绝对阈值未达标、PG 慢 SQL 现象、CPU/内存差异与对比局限均列为遗留风险。
- **风险 1（绝对基线未达，两栈共有）**：两栈均未达 `perf/mixed.js` 的 `findPending p95 ≤ 500 ms` 阈值（PG 798.8 ms / MySQL 1041.3 ms），且本轮吞吐 90.6/83.3 req/s 明显低于 2026-10 历史文档的 ~362 req/s（不同应用版本与运行条件，仅作参考）。PG `pg_stat_statements` 指向 findPending 链路的 Flowable 查询（ACT_RU_EXECUTION+PROCDEF 单查询总耗时 525 s、平均返回 500 行/次；ACT_RU_TASK count/select 合计 260 s），MySQL 慢日志虽无 ≥100 ms 单语句，但总延迟同样被 findPending 拉高；PG 侧慢 SQL（≥100 ms）30 条（合计 3615.6 ms，最大 175.9 ms）而 MySQL 0 条，均说明绝对阈值与慢 SQL 治理仍需后续优化。**后续应单独立项做 findPending/Flowable 查询计划与索引优化（评审修复已移除原 MySQL optimizer hint，但尚未重跑压测；需复测评估分页计数/列表查询与连接池/GC），复测后再按当前应用版本校准性能阈值**；这不改变本次「同环境单轮相对 MySQL 吞吐不退化」的限定结论，也不构成绝对阈值通过。
- **风险 2（测量方差与局限）**：单机单轮正式轮，MySQL 同负载两次正式轮吞吐 52.1 / 83.3 req/s 说明存在主机调度/热身方差；MySQL 侧为 `486d0d51` 应用，PG 侧为当前 tip（含 T02–T05 PG 兼容修复，非纯数据库变量）；PG 服务端 CPU/内存更高（626.4%/2331.5 MiB 均值 vs 509.0%/1840.9 MiB），绝对数字不能移植到生产，建议生产前在目标硬件以多轮中位数复测。

## 10. 残留风险与后续

1. **H2 合同测试仍保留 test-only 历史 schema**：生产 Flyway 只有 PostgreSQL V1 基线 + V2 用户角色唯一约束 + V3 兼容口径 + demo 迁移（当前普通版本 3、迁移 3 条）；H2 合同测试通过 `classpath:db/h2migration` 加载 test-only 旧 MySQL 迁移快照，真实 PostgreSQL 测试（`db:verify` / `db:integration`）逐步替代，后续新增迁移只写 PostgreSQL 方言。
2. **本地无真实业务数据**：旧 MySQL 卷为开发/演示/测试数据，本次不做数据搬迁；若未来出现真实业务数据，须另立迁移方案（#666）并保留原卷，不在切换范围自动迁移/删除。
3. **旧版回滚边界**：回滚必须匹配旧编排/旧镜像/旧数据版本；`486d0d51` 与 `b948803d` 的旧编排一致。旧 MinIO 卷属主为 root，升级到非 root MinIO 前需按手册用 `--user 0:0` 修正（仅在保留旧数据时）。旧客户端镜像（旧项目前缀的 `client` 等）若早于 #535 仍监听 80，回滚应以对应提交重建或使用匹配版本镜像。
4. **镜像构建环境差异**：本机 Docker 容器无法访问外网 Maven/npm，本次演练/回归/性能对比使用宿主机构建的 jar/dist 覆盖本地运行时镜像；未在本机重跑 Dockerfile 完整构建与发布镜像构建。CI 的 PR/Regression/Security 与 Release 流程仍以 Buildx 构建正式镜像，发版前应按 CI 验证。
5. **ZAP 本机首次启动超时**：需预先准备 ZAP 2.17.0（SHA256 校验通过）并允许首次 addon 更新检查；CI 周任务已缓存 ZAP 且承载常态化被动扫描，PR 日常安全口径为 76 定向 + 22 浏览器用例。
6. **性能对比局限**：单机单轮对比，绝对数字不可移植；MySQL 侧使用 `486d0d51`（迁移前最后一版代码），PostgreSQL 侧为当前 tip（包含 T02–T05 的 PG 兼容修复），存在应用代码差异；负载为 `perf/mixed.js` 20 VU 混合读写（含登录 5%）、慢 SQL 阈值 100ms，不覆盖所有业务域路径；两栈均未达 findPending p95≤500ms，PG 慢 SQL ≥100ms 30 条且服务端 CPU/内存更高，原 MySQL optimizer hint 已在评审修复中移除但未重跑压测。旧 MySQL 版 `perf/ops` 脚本已归档到 `perf/ops/archive-mysql/`（README 含复跑步骤），供同环境复现该对比。
7. **Redis 未纳入整栈数据恢复清单**：Redis 承载权限失效/在线会话（AOF），整栈恢复仅重建空卷时用户需重新登录；权限失效状态可从数据库重建，按现有设计接受。
8. **历史文档**：`docs/testing/plan.md` 仍记录 2026-10 的五类测试计划/MySQL 栈快照（历史文档保留不改写），本报告与 [report.md](report.md) 为 PostgreSQL 迁移 P0 当前验收口径。
9. **PostgreSQL 兼容口径差异（ADR 0111）**：用户名保持旧 MySQL 的大小写不敏感语义（`LOWER(username)` 表达式唯一索引，保留原大小写显示）；`sys_dict_type.dict_type`、`sys_config.config_key` 等其余文本唯一键按 PostgreSQL 默认区分大小写；可空时间列倒序统一 `DESC NULLS LAST`。若 #666 导入真实数据时出现非用户名的文本唯一键大小写冲突，按该 ADR 口径单独处理。

## 11. 结论与签署

- **结论**：`feat/pg-migration-639` 的迁移/功能/数据/安全/回归/恢复演练满足 P0 验收标准，可进入后续知识库版本/检索功能建设；验收发现的 PostgreSQL 兼容缺陷与安全/恢复脚本缺陷均已修复并回归验证。性能仅保留「同环境同数据同负载相对 MySQL 吞吐不退化、整体与 findPending 延迟更低」的限定结论；绝对阈值未达标（两栈共有）、PG 慢 SQL/服务端 CPU 与内存更高、MySQL 侧旧代码与单机单轮等遗留风险见 §9/§10，不作为性能绝对通过或「无回退」声明。
- **验收人**：T07 实现者（自动化实测）；**日期**：2027-01-01。
- 复跑入口：恢复/回滚见 §3/§4 命令；全量 `TZ=Asia/Shanghai ./scripts/verify.sh`；真栈 `make regression`；安全 `ZAP_HOME=… ./scripts/test-round.sh ci-security`；真实库 `make db-verify && make db-integration`；发布构建 `make release-build`；性能脚本见 §9。
