# 生产部署

本文描述如何用 `compose.prod.yaml` 在一台 Linux 宿主上部署灵枢办公（Lingshu OA）。它与本机演示栈
（`compose.yaml`）是两套相互独立、可同机并行的编排：项目名不同（`lingshu-oa-prod` 与目录名）、
网段不同、镜像来源不同、profile 与数据初始化方式不同。

目标读者是运维或具备 Docker 基础的实施人员。演示与本地开发的说明见
[Compose 演示环境](../development/compose-demo.md) 与 [本地启动](../development/local-dev.md)。
镜像标签如何产生（`dev` → `main` 发版、打 `v*` 标签、hotfix）见 [发版流程](../development/release.md)。

## 与演示栈的差异

| 维度 | 演示栈 `compose.yaml` | 生产编排 `compose.prod.yaml` |
| --- | --- | --- |
| 项目名 | 随目录名 | 固定 `lingshu-oa-prod` |
| Spring profile | `dev,demo` | `prod`（不带 dev、不带 demo） |
| 演示种子数据 | demo profile 播种账号与示例审批 | 不播种，只有基础表与种子菜单 |
| 接口文档 | demo 关闭 | prod 关闭 |
| 镜像 | 本机构建 | GHCR 版本化标签，`pull` 获取 |
| 密钥 | 库口令、JWT、S3 都有弱默认值 | 全部必填，缺失即 `config` 失败 |
| 端口 | 五个服务都映射宿主端口 | 只映射客户端入口与对象存储 |
| 资源 | 无限制 | `deploy.resources` 上限与预留 |
| 日志 | 10m × 3 | 10m × 5（可调） |
| 健康检查 | 后端用 readiness 探针 | 后端用 `/actuator/health`，前端 HTTP 探活 |

## 前置条件

- Docker Engine 24+ 与 Compose v2.23.1+（支持内联 configs.content）；建议 4 vCPU / 8 GB 内存起步（编排的内存上限合计约 5.8 GB）。
- **支持架构 `linux/amd64` 与 `linux/arm64`**：两个发布镜像都以 manifest list 形式同时发布这两个
  平台（`v1.0.0` 只有 amd64，自 #430 起补齐），x86 服务器与 Apple Silicon、ARM 云主机都能直接
  `pull`。宿主是别的架构（如 `ppc64le`、`riscv64`）时拉取会报 `no matching manifest`；
  编排里的第三方镜像（PostgreSQL/pgvector、Redis、MinIO）也都提供了 arm64 变体。
- 可拉取 `ghcr.io/lautung/lingshu-oa-server` 与 `ghcr.io/lautung/lingshu-oa-web` 的凭据
  （公开仓库可直接拉；私有仓库先 `docker login ghcr.io`）。
- 一个对外入口（反向代理/负载均衡）承接 TLS 与访问控制。`client` 容器内 nginx 以非 root
  （uid 101）监听纯 HTTP 的 8080 端口，宿主通过 `LINGSHU_OA_HTTP_PORT` 映射，TLS 不在容器内终止。
- 浏览器可访问的对象存储地址：可以是同机 MinIO 的对外入口，也可以是外部 S3 兼容服务。
  该地址会同时用于后端预签名与前端 CSP，必须是最终用户可达的来源。

## 必需环境变量

把 `.env.example` 复制为 `.env` 放在仓库根（或 `compose.prod.yaml` 同目录），逐项填写。
下表的「缺失时」一列即 `docker compose -f compose.prod.yaml config` 的行为。

### 镜像版本

| 变量 | 说明 | 缺失时 |
| --- | --- | --- |
| `LINGSHU_OA_VERSION` | GHCR 镜像标签，来自 `v*` 发布流（如 `1.0.0`），须与前后端镜像同时存在 | 失败 |

### 数据库与缓存

| 变量 | 说明 | 缺失时 |
| --- | --- | --- |
| `POSTGRES_PASSWORD` | PostgreSQL 初始化管理口令，仅数据库容器使用 | 失败 |
| `POSTGRES_APP_PASSWORD` | 应用账号 `lingshu_app` 的独立强口令，须与管理口令不同 | 失败 |
| `POSTGRES_USER` | 管理账号，禁止使用 `lingshu_app`，默认 `lingshu`；首次初始化时由镜像创建为超级用户 | 用默认值 |
| `POSTGRES_DB` | 库名，默认 `lingshu_oa` | 用默认值 |
| `REDIS_PASSWORD` | Redis 访问口令；Redis 以 `--requirepass` 启动，且开启 AOF | 失败 |

PostgreSQL 使用 `pgvector/pgvector:0.8.1-pg16` 镜像（含 `vector` / `pg_trgm` / `pg_stat_statements`），
启动参数固定 `shared_preload_libraries=pg_stat_statements` 与 `timezone=Asia/Shanghai`；
空卷初始化时管理员预装三个扩展，V1 的 IF NOT EXISTS 会跳过它们。应用账号在 public 下建表，
负责 Flyway 迁移和 Flowable 建表，无超级用户、建库或创建角色权限。备份保留对象属主，恢复时保留相同的角色名。
Redis 是权限失效与在线会话的存储，必须持久化（本编排使用 AOF + `redis-data` 卷）。

#### 已有 PostgreSQL 卷首次切换

初始化脚本仅在空卷自动执行。已用旧版生产编排建库时，先备份并停业务，保留原管理账号和密码，
填好 `POSTGRES_APP_PASSWORD`。以下命令仅适用于本应用独占的数据库且尚无 `lingshu_app` 角色的情况。
它在单个事务内创建角色并转交 public 下原管理账号持有的应用表（包括 Flyway 和 Flowable 表及附属序列），
保留扩展对象的属主。不要删除旧卷或对管理员执行全库 REASSIGN OWNED。

```bash
docker compose -f compose.prod.yaml stop lingshu-oa-server client
docker compose -f compose.prod.yaml up -d --wait postgres
docker compose -f compose.prod.yaml exec -T postgres \
  sh -c 'exec psql -X -1 -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /docker-entrypoint-initdb.d/10-app.sql -f -' <<'SQL'
SELECT format('ALTER TABLE %I.%I OWNER TO lingshu_app', schemaname, tablename)
FROM pg_tables t
WHERE schemaname = 'public' AND tableowner = current_user
  AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_class'::regclass
    AND d.objid = format('%I.%I', t.schemaname, t.tablename)::regclass AND d.deptype = 'e')
\gexec
SQL
# 确认上一步成功后再启动
docker compose -f compose.prod.yaml up -d --wait
```

后续轮换密码时，先用管理员在 psql 中执行 `\password lingshu_app`，同步修改 .env 并重建容器。
单独改环境变量不会修改已有卷内的密码。

### 应用密钥与对象存储

| 变量 | 说明 | 缺失时 |
| --- | --- | --- |
| `JWT_SECRET` | JWT 签名密钥，至少 64 个 UTF-8 字节；`openssl rand -base64 64 \| tr -d '\n'` | 失败 |
| `S3_ACCESS_KEY` | 对象存储 Access Key，同时是 MinIO 的 root 用户 | 失败 |
| `S3_SECRET_KEY` | 对象存储 Secret Key，同时是 MinIO 的 root 口令 | 失败 |
| `S3_BUCKET` | 附件桶名（默认约定 `lingshu-oa-attachments`） | 失败 |
| `S3_PUBLIC_ENDPOINT` | 浏览器可达的对象存储地址（如 `https://oss.example.com`），同时用于前端 CSP | 失败 |
| `S3_REGION` | 对象存储区域，默认 `us-east-1` | 用默认值 |

`S3_ENDPOINT`（容器内地址）默认 `http://minio:9000`（同编排的 MinIO 服务名），不需要手配；
使用外部对象存储时在 `.env` 里改成外部服务的内网地址。`.env.example` 的默认值就是容器可用地址，
用本机 `java -jar` 或宿主工具直连时才改成 `http://localhost:9000`。

### 网络与端口

| 变量 | 说明 | 默认值 |
| --- | --- | --- |
| `PROD_SUBNET` | 生产栈固定子网 | `172.31.251.0/24` |
| `PROD_CLIENT_IP` | `client` 容器固定地址；后端只把这一条 `/32` 配成受信代理 | `172.31.251.10` |
| `LINGSHU_OA_HTTP_PORT` | 客户端入口映射到宿主的端口 | `8080` |
| `S3_PUBLIC_PORT` | MinIO S3 端口映射到宿主的端口 | `9000` |

PostgreSQL、Redis 与 MinIO Console 不映射宿主端口。入口代理把 HTTPS 终止后转发到
`LINGSHU_OA_HTTP_PORT`，并由它负责追加 `X-Forwarded-For`；`client` 容器是后端唯一的受信代理，
所以后端只读它追加的来源头（见 ADR 0064）。

### 可选调优

| 变量 | 说明 | 默认值 |
| --- | --- | --- |
| `FLOWABLE_DATABASE_SCHEMA_UPDATE` | 首次部署由引擎建 `ACT_*`/`FLW_*` 表；建好后可置 `false` | `true` |
| `LINGSHU_OA_SQL_SLOW_SQL_ENABLED` | 慢 SQL 采集，生产默认关闭，排障时临时打开 | `false` |
| `LINGSHU_OA_SQL_SLOW_SQL_THRESHOLD_MS` | 慢 SQL 阈值（毫秒），开启采集时生效 | `500` |
| `HIKARI_MAXIMUM_POOL_SIZE` | 数据库连接池上限 | `25` |
| `ATTACHMENT_MAX_FILE_SIZE_BYTES` | 附件单文件上限（字节） | `52428800` |
| `S3_UPLOAD_URL_TTL` / `S3_DOWNLOAD_URL_TTL` / `S3_PENDING_TTL` / `S3_CLEANUP_INTERVAL` | 预签名有效期、待清理附件保留与清理周期（ISO-8601 Duration） | `PT5M` / `PT15M` / `PT24H` / `PT1H` |
| `LOG_MAX_SIZE` / `LOG_MAX_FILE` | 日志轮转单文件上限与保留份数 | `10m` / `5` |
| `POSTGRES_*` / `REDIS_*` / `MINIO_*` / `SERVER_*` / `CLIENT_*` 的 `CPU`、`MEMORY` | 各服务资源上限与预留 | 见 `.env.example` |
| `TZ` | 后端容器的 JVM 默认时区，须与 DB 会话时区、Jackson 输出同源（ADR 0031） | `Asia/Shanghai` |

PostgreSQL（pgvector）与 Redis 基础镜像在 `compose.yaml` / `compose.prod.yaml` 中固定为 `tag@sha256`（multi-arch digest），不提供 `POSTGRES_VERSION` / `REDIS_VERSION` 环境变量覆盖；升级时同时修改两个编排里的 tag 与 digest，并由 `check:container` 校验二者一致。

`TZ` 不能单独改：JVM 默认时区、PostgreSQL 容器 `timezone=Asia/Shanghai`（及 Hikari
`connection-init-sql: SET TIME ZONE 'Asia/Shanghai'`）、`SPRING_JACKSON_TIME_ZONE` 是三处同一口径。
只改其中一处时，`LocalDate.now()` 系的业务日（今日日程、报销明细「不晚于今天」、
考勤归日）会在本地日界的头几个小时落到前一天。

## 配置校验

启动前先只做解析，缺变量会立刻报错并指出变量名：

```bash
docker compose -f compose.prod.yaml config -q
```

也可以只做一次完整渲染检查（会打印解析后的完整编排，注意输出含密钥）：

```bash
docker compose -f compose.prod.yaml config >/dev/null
```

## 拉取镜像与启动

```bash
# 1. 准备 .env（参考上一节的变量表）
cp .env.example .env
${EDITOR:-vi} .env

# 2. 校验编排与密钥
docker compose -f compose.prod.yaml config -q

# 3. 拉取版本化镜像
docker compose -f compose.prod.yaml pull

# 4. 启动并等待全部健康
docker compose -f compose.prod.yaml up -d --wait
```

`up -d --wait` 会等 PostgreSQL/Redis/MinIO 健康、`minio-init` 建桶完成、后端 `/actuator/health`
返回 `UP`、客户端 HTTP 探活通过后才返回。首次启动时 Flyway 建业务表与扩展、Flowable 建引擎表，
会比后续启动慢几十秒。

拉到的镜像是否覆盖本机架构，可以先核一次（`compose` 按宿主架构自动选条目，选不中就在 `pull` 时失败）：

```bash
docker manifest inspect ghcr.io/lautung/lingshu-oa-server:${LINGSHU_OA_VERSION} \
  | grep -o '"architecture": *"[a-z0-9]*"'
```

`v1.0.0` 只会打印 `amd64`；`v1.0.1` 起应当打印 `amd64` 与 `arm64` 两个条目。

浏览器访问 `https://<入口域名>`；入口代理的回源地址是 `http://127.0.0.1:${LINGSHU_OA_HTTP_PORT}`。

## 健康检查与日志

| 组件 | 检查方式 |
| --- | --- |
| `lingshu-oa-server` | 容器内 `curl http://127.0.0.1:8800/actuator/health`，要求 `"status":"UP"` |
| `client` | 容器内 `wget --spider http://127.0.0.1:8080/`（非 root nginx 监听 8080） |
| `postgres` | `pg_isready -h 127.0.0.1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"` |
| `redis` | `redis-cli -a ... ping` 返回 `PONG` |
| `minio` | `/minio/health/live` |

prod 关闭了 actuator 探针（`/actuator/health/liveness`、`/actuator/health/readiness` 不可读），
因此编排只探测聚合的 `/actuator/health`。不要把探针改回 readiness，否则健康检查会一直失败。

日常查看与排障：

```bash
docker compose -f compose.prod.yaml ps
docker compose -f compose.prod.yaml logs -f --tail=200 lingshu-oa-server
docker compose -f compose.prod.yaml logs --since 30m client
```

每条服务都配置了 json-file 轮转（`max-size`/`max-file`），避免日志无限增长。采集到集中式日志平台时，
把 `logging` 驱动换成对应插件即可，不要同时保留宿主上的无限留存。

## 升级

1. 确认新版本镜像已发布到 GHCR（`v*` 发布流）。
2. 备份数据库与对象存储（见下一节）。
3. 修改 `.env` 的 `LINGSHU_OA_VERSION`。
4. 拉取并滚动替换：

   ```bash
   docker compose -f compose.prod.yaml pull
   docker compose -f compose.prod.yaml up -d --wait
   ```

5. 观察 `/actuator/health` 与业务登录。Flyway 升级在启动时自动执行；升级前务必先备份，
   它的迁移不可自动回退。

只改了环境变量时不需要重建镜像，`up -d` 会重建容器并保留卷。

从 MinIO 仍以 root 运行的旧版本首次升级到 `1001:0` 版本时，需先按「数据持久化」一节的
**旧卷权限（#535）** 修正 `lingshu-oa-prod_minio-data` 属主，再执行 `up -d --wait`。

## 回滚

1. 把 `LINGSHU_OA_VERSION` 改回上一个可用标签。
2. `docker compose -f compose.prod.yaml up -d --wait`。
3. 若本次升级包含数据库迁移，按发布说明用备份恢复数据库后再回滚镜像；不要只回滚镜像而
   保留新 schema，Flyway 在校验和/版本不匹配时会拒绝启动。

回滚不删除卷：

```bash
docker compose -f compose.prod.yaml down --remove-orphans
```

**从 MySQL 版本回滚（#646）**：应用与数据版本必须匹配。旧版 MySQL 编排与镜像
（`mysql:8.4@sha256:40cbe63f35f4ebcf8261d4bf3eceabce8a7d0043fef38b36315206a0c91a60ea`）保留在
git 历史（切换前提交 `b948803d` 或旧发布 tag）与旧数据卷 `lingshu-oa-prod_mysql-data` 中；新编排
不再声明 `mysql-data`，`docker compose -f compose.prod.yaml down --volumes` 不会删除它。
需要回滚到旧版 MySQL 时，取出当时的 `compose.prod.yaml` 与版本标签，确认 `lingshu-oa-prod_mysql-data`
卷完整后再启动；旧迁移与切库材料见 `server/sql/archive-mysql/README.md`。不要把 PostgreSQL
数据混入旧 MySQL 卷，也不要对旧项目执行 `down --volumes`。

## 数据持久化

四个命名卷承载全部状态，编排里的服务名与卷名固定，不要改成匿名卷：

| 卷 | 挂载点 | 内容 |
| --- | --- | --- |
| `lingshu-oa-prod_postgres-data` | `/var/lib/postgresql/data` | 业务表、Flowable 引擎表、扩展与附件元数据 |
| `lingshu-oa-prod_redis-data` | `/data` | AOF 落盘的权限失效与在线会话 |
| `lingshu-oa-prod_minio-data` | `/bitnami/minio/data` | 附件二进制 |
| `lingshu-oa-prod_process-definitions` | `/var/lib/lingshu-oa/process-definitions` | 上传的流程定义包 |

生产环境应把上述卷落到底层有备份能力的存储，并纳入定期备份。

**旧卷权限（#535）**：`minio` 以非 root 的 `1001:0` 运行，数据挂载点是镜像声明的
`/bitnami/minio/data`。新建卷首次挂载时会继承镜像内目录权限（`0:0 775`，`1001:0` 可写）；
从 MinIO 仍以 root 运行的旧版本升级时，既有 `lingshu-oa-prod_minio-data` 卷及对象属于 root，
MinIO 会因为写权限不足启动失败。确认已备份后停栈并修正属主再启动：

```bash
docker compose -f compose.prod.yaml down --remove-orphans
docker run --rm --user 0:0 -v lingshu-oa-prod_minio-data:/bitnami/minio/data --entrypoint chown \
  bitnamilegacy/minio:2025.7.23-debian-12-r5@sha256:6dabb4a2088c9a79908de3bc05f4586c23ad2182c8908e7e3acbf61c1467fb20 -R 1001:0 /bitnami/minio/data
docker compose -f compose.prod.yaml up -d --wait
```

**先明确一点**：`.env` 只由 compose 读取，不会导出到你的 shell。因此命令里**不要**写
`$POSTGRES_PASSWORD`、`$S3_ACCESS_KEY` 这类宿主变量——它们展开为空，备份会以空口令失败或
导出错库。用下面两种写法之一。

推荐写法（密钥不进宿主环境，变量在容器内展开）：

```bash
mkdir -p backup/minio backup/process-definitions

# 数据库逻辑备份：POSTGRES_USER / POSTGRES_DB 由容器自身环境展开；--clean --if-exists 让
# 备份可在新库/已停业务连接的库上重建对象；gzip 在宿主侧，输出写到当前目录。
docker compose -f compose.prod.yaml exec -T postgres \
  sh -c 'exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --format=plain --no-privileges --clean --if-exists' \
  | gzip > backup-$(date +%F).sql.gz

# 对象存储：mc 用 --env-file 读 .env，别名在容器内用 S3_ACCESS_KEY / S3_SECRET_KEY 构造，
# 宿主的 shell 不需要也不应该持有这些值。--user + HOME=/tmp 让备份文件归当前宿主用户所有
# （minio-client 镜像默认 uid 1001，Linux 上普通用户创建的 backup/minio 目录对 1001 不可写）。
# 注意链式命令只在最后一步加 exec：在 alias set 前加 exec 会替换掉 shell，&& 后的 mirror
# 根本不会执行，备份目录为空却仍以 0 退出。
docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp \
  --network lingshu-oa-prod_default --env-file .env \
  -v "$PWD/backup/minio:/backup" --entrypoint /bin/sh \
  bitnamilegacy/minio-client:2025.7.21-debian-12-r3@sha256:73bd39f7899a0cef12b8dd5df13aa93a3ed1aaa44236542442e9ac76819ac158 \
  -c '/opt/bitnami/minio-client/bin/mc alias set src http://minio:9000 "$S3_ACCESS_KEY" "$S3_SECRET_KEY" \
      && exec /opt/bitnami/minio-client/bin/mc mirror --overwrite "src/$S3_BUCKET" /backup'

# 流程定义归档：模板发布 zip 与数据库里的 publication 记录一一对应，必须与数据库一起备份。
# 只恢复数据库不恢复这个卷时，模板会因缺少发布产物而不可发起（/admin/process/findStartable 为空）。
docker run --rm -v lingshu-oa-prod_process-definitions:/src:ro \
  -v "$PWD/backup/process-definitions:/backup" --entrypoint tar \
  nginx:alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8 \
  czf /backup/process-definitions.tgz -C /src .
```

临时排障写法（把 `.env` 导入当前 shell，然后照旧用宿主变量）。只在交互式一次性执行时使用：
导入后当前 shell 的所有子进程都能看到密钥，退出该 shell 才结束；写进脚本或 CI 会把这些值留给
后来的进程与日志。

```bash
set -a; . ./.env; set +a   # 之后 $POSTGRES_USER / $POSTGRES_PASSWORD / $S3_ACCESS_KEY ... 才可用
docker compose -f compose.prod.yaml exec -T postgres \
  sh -c 'exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --format=plain --no-privileges --clean --if-exists' \
  | gzip > backup-$(date +%F).sql.gz
```

三项备份的验收口径（恢复前逐项核对，缺一项都不算完整备份）：

- **数据库**：`gzip -t` 通过、文件非空、解压尾部含 `-- PostgreSQL database dump complete`。
  `exec` 让 `pg_dump` 成为容器内 PID 1，`docker compose exec -T` 的退出码就是它的退出码，管道前半段
  失败不会被 gzip 掩盖（脚本里配合 `set -o pipefail`）。
- **对象存储**：`find backup/minio -type f` 有输出，且对象相对路径与原桶一致（例如 `attachments/...`）。
- **流程定义**：`backup/process-definitions/process-definitions.tgz` 非空且 `tar -tzf` 可读。

恢复数据库（升级回滚且数据卷仍完整时；先停业务容器，避免连接占用；`--clean` dump 会重建对象）：

```bash
docker compose -f compose.prod.yaml stop lingshu-oa-server client
gunzip -c backup-<日期>.sql.gz | docker compose -f compose.prod.yaml exec -T postgres \
  sh -c 'exec psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
docker compose -f compose.prod.yaml up -d --wait
```

整栈恢复（数据卷丢失或重建环境；数据库、对象存储与流程定义目录必须一起恢复）：

```bash
# 1. 用空卷重建数据服务（只删除当前项目卷；旧 MySQL 卷不受影响）
docker compose -f compose.prod.yaml down --volumes --remove-orphans
docker compose -f compose.prod.yaml up -d --wait postgres redis minio minio-init

# 2. 恢复数据库
gunzip -c backup-<日期>.sql.gz | docker compose -f compose.prod.yaml exec -T postgres \
  sh -c 'exec psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'

# 3. 恢复对象存储（minio-init 已建好桶；方向是本地备份目录 → 桶）
docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp \
  --network lingshu-oa-prod_default --env-file .env \
  -v "$PWD/backup/minio:/backup" --entrypoint /bin/sh \
  bitnamilegacy/minio-client:2025.7.21-debian-12-r3@sha256:73bd39f7899a0cef12b8dd5df13aa93a3ed1aaa44236542442e9ac76819ac158 \
  -c '/opt/bitnami/minio-client/bin/mc alias set src http://minio:9000 "$S3_ACCESS_KEY" "$S3_SECRET_KEY" \
      && exec /opt/bitnami/minio-client/bin/mc mirror --overwrite /backup "src/$S3_BUCKET"'

# 4. 恢复流程定义目录（卷不存在时先 docker volume create lingshu-oa-prod_process-definitions）
docker run --rm -v lingshu-oa-prod_process-definitions:/dst \
  -v "$PWD/backup/process-definitions:/backup:ro" --entrypoint sh \
  nginx:alpine@sha256:25a0ee122bb000ec1286aa01f6dd34c8e01fb1a2c730e723398c513093cdc2c8 \
  -c 'tar xzf /backup/process-definitions.tgz -C /dst'

# 5. 启动全栈并等健康，再核对健康检查、登录、待办/已办、附件下载与可发起模板
docker compose -f compose.prod.yaml up -d --wait
```

`docker compose -f compose.prod.yaml down --volumes` 会删除以上全部当前项目数据卷
（`postgres-data` / `redis-data` / `minio-data` / `process-definitions`），只在确认要重建环境时使用；
旧版 MySQL 卷 `lingshu-oa-prod_mysql-data` 已不在编排声明中，不会被它删除。

## 安全与运维提示

- `.env`、备份与导出日志含明文密钥，不要提交到仓库（`.env` 与 `.env.*` 已在 `.gitignore`）。
- `JWT_SECRET` 轮换会让所有已签发 token 失效，需要安排在维护窗口。
- 附件桶保持私有；下载走后端按审批成员身份校验后的预签名地址，不要给桶开匿名读。
- 入口代理必须追加（而不是透传）`X-Forwarded-For`，并保证只有它能访问客户端的宿主端口；
  后端只信任 `client` 容器这一条固定地址。
- `client` 容器内 nginx 使用 `nginxinc/nginx-unprivileged` 镜像，以非 root（uid 101）运行并监听
  8080，不绑定特权端口；`minio` 以非 root（`1001:0`）运行。
- 生产不开 springdoc（`/v3/api-docs`、`/swagger-ui` 返回 404），入口不要额外放开这两个路径。
