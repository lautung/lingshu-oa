# Compose 演示环境

2026-10-28 在本机（macOS arm64、Docker Desktop 29.6.2、Compose 5.3.1、10 vCPU / 8 GB）实测通过，
下文的时间与版本均来自这次运行（#646 起编排数据库已切换为 PostgreSQL + pgvector）。
测试基线的判定命令是 `./scripts/compose-baseline-check.sh`。

## 环境要求

- Docker Desktop（或等价 Docker 引擎）与 Compose v2。
- 可用内存 8 GB 以上：`postgres`、`redis`、`minio`、`lingshu-oa-server`、`client` 五个容器同时运行。
- 端口 `5432`、`6379`、`9000`、`9001`、`8800`、`9530` 空闲。这些端口与本地开发路径
  （`npm run dev` 的 9530、`java -jar` 的 8800、系统 PostgreSQL 5432、系统 Redis 6379）**冲突**，
  跑 Compose 前先停掉本地开发进程与系统服务。
- 网络受限（镜像站/代理）时通过下面两个环境变量指定镜像源，留空则用官方源：

  ```bash
  export MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public
  export NPM_REGISTRY=https://registry.npmmirror.com
  ```

  它们是可选的构建参数，默认不改变标准行为。

## 启动

从仓库根目录运行：

```bash
docker compose up -d --build --wait
```

Compose 会启动 PostgreSQL（pgvector）、Redis、MinIO、Spring Boot 服务和前端。Flyway 创建业务表、
扩展、抄送表和演示账号（PG V1 基线 + `db/demo-migration`）；Flowable 首次启动时创建 `ACT_*` / `FLW_*`
引擎表。浏览器打开 `http://localhost:9530`。

`--wait` 会在所有服务就绪后才返回；不加 `-d` 则是前台模式，日志直接打到终端。

### 镜像与版本

| 服务 | 镜像 | 实测版本 |
|---|---|---|
| postgres | `pgvector/pgvector:0.8.1-pg16` | PostgreSQL 16 + pgvector 0.8.1（含 pg_trgm、pg_stat_statements） |
| redis | `redis:7.4-alpine` | Redis 7.4.12 |
| minio | `bitnamilegacy/minio:2025.7.23-debian-12-r5@sha256:6dabb4a2088c9a79908de3bc05f4586c23ad2182c8908e7e3acbf61c1467fb20` | MinIO DEVELOPMENT.2025-07-23T15-54-02Z |
| minio-init | `bitnamilegacy/minio-client:2025.7.21-debian-12-r3@sha256:73bd39f7899a0cef12b8dd5df13aa93a3ed1aaa44236542442e9ac76819ac158` | mc 2025-07-21 |
| lingshu-oa-server | 本地构建（`server/lingshu-oa-server/Dockerfile`） | JDK 21 / Spring Boot 4.2.1 / Flowable 8.0.0 |
| client（源码在 `web/`） | 本地构建（`web/Dockerfile`） | 构建镜像 node 22.24，运行镜像 nginxinc/nginx-unprivileged:1.31-alpine（非 root，容器内 8080） |

MinIO 的官方镜像 `minio/minio`、`minio/mc` 已从 Docker Hub 与 quay.io 撤下（Docker Hub 返回
`object not found`，quay 匿名拉取返回 401），所以这里使用 Bitnami 存档的同一条上游二进制线。
上表的 postgres/redis/minio 镜像在 `compose.yaml` 中固定为 `tag@sha256` digest（不通过环境变量覆盖）；换版本时同时更新 tag、digest、`compose.prod.yaml`、Testcontainers 的 `PostgresTestDatabase` 与本节表格。

### 端口

| 页面/服务 | 地址 |
|---|---|
| 前端 | `http://localhost:9530` |
| 后端 API | `http://localhost:8800` |
| PostgreSQL | `localhost:5432`（`POSTGRES_PORT` 可覆盖；账号 `lingshu`/`lingshu`，库 `lingshu_oa`） |
| 后端健康检查 | `http://localhost:8800/actuator/health`（聚合）、`/actuator/health/readiness`（就绪探针） |
| MinIO Console | `http://localhost:9001` |
| MinIO S3 | `http://localhost:9000` |

### 来源地址与受信代理

登录失败计数、注册限流与操作日志共用同一个来源解析（#262，ADR 0064）。Compose 固定子网
`172.31.250.0/24`，客户端 nginx 拿固定地址 `172.31.250.10`，后端只把这一条 `/32` 配成
`TRUSTED_PROXIES`：

- 经 `9530` 的请求：后端对端是 client 容器（受信），按 nginx 追加的 `X-Forwarded-For`
  取真实客户端来源；
- 直连 `8800` 的请求：后端对端是网桥网关，不在 `/32` 里，客户端自带的 `X-Real-IP` /
  `X-Forwarded-For` 一律忽略，换头不会产生新的限流桶或伪造审计来源。

固定地址是为了「受信集合」可配置：如果信任整个子网，宿主直连 8800 的网关地址也会被当成
代理。换网段或地址时成对设置 `DEMO_SUBNET` / `DEMO_CLIENT_IP`（后端从 `DEMO_CLIENT_IP`
拼出 `/32`）；同一台机器并行跑多个 Compose 项目时用它们避让网段冲突。

本地不起 Compose、直接 `java -jar` 调后端时默认同样不信任转发头；需要从本机模拟代理时
显式设置 `TRUSTED_PROXIES=127.0.0.1/32` 再启动。

### 演示账号

密码均为 `111111`：

| 用户名 | 用途 |
|---|---|
| `admin` | 配置与办事（配置菜单权限来自种子角色「配置管理员」） |
| `user` | 只办事，没有配置菜单权限 |
| `alice` | 发起审批 |
| `bob` | 查看待处理并完成一条审批 |
| `carol` | 查看被抄送的审批 |

已结束场景由 Bob 处理。演示数据包含一条 Bob 待处理的审批、一条已结束审批、Carol 的节点抄送，
以及一条保存在 MinIO 的附件和对应元数据。

考勤演示数据由 demo 迁移 `V141` 种下（#284，ADR 0073 §种子草案）：`演示部门`（负责人 Bob，
Alice/Bob/Carol 划入）、`演示班次`（9:00–18:00、午休 12:00–13:00）与 `演示考勤组`（周一至周五，
Alice 入组）、当年节假日（休假日与补班日各若干）、Alice 与 Admin 各 40 小时年假，以及
`attendance.leave` / `attendance.overtime` 两份业务审批模板（单节点部门负责人）与
`oa_business_template` 映射。于是演示栈可走通「Alice 打卡 → 提交请假 → 部门负责人 Bob 审批 →
余额扣减 → 月度统计」整条链路。

### 接口文档

演示栈以 `dev,demo` 启动，后加载的 `application-demo.yml` 覆盖了 `dev` 的接口文档开关：
匿名面**不提供** `/v3/api-docs` 与 `/swagger-ui/index.html`（#140）。这是有意的——演示栈的
8800 端口直接对外开放，保留文档等于把全部端点、参数与数据模型交给未登录访问者。

本地需要看接口文档时只跑 `dev`：用 `java -jar target/lingshu-oa-server.jar --spring.profiles.active=dev`
起后端（`application.yml` 不再硬绑 `dev`，独立启动默认关闭接口文档）。前端 `npm run dev` 只是 9530 的 Vite 开发服务器，接口文档由 8800
后端提供，和前端是否运行无关。前端 nginx 同时设置了 `server_tokens off`，`Server` 头只回
`nginx`，不带版本号。

### 演示审批的发布

演示迁移只把三份演示模板种成**未发布**（`status=0`）：「演示请假申请」（`demoApproval`）、
「演示考勤请假审批」（`attendanceLeave`）与「演示考勤加班审批」（`attendanceOvertime`）。
`lingshu-oa-server` 以 `dev,demo` 启动时，`DemoApprovalPublisher` 先读 classpath 的
`processes/*.bpmn20.xml` 现打流程 zip 写入 `process-definitions`，再走正常发布流程，把发布记录、
Flowable 部署和 `status=1` 一次性补齐；考勤两份模板的部门负责人规则随发布冻结成
`oa-approvers.json` sidecar。随后 `DemoScenarioSeeder` 才生成待处理、已结束、抄送和附件场景。
整个过程没有手工步骤。

重复启动只读不写：模板已发布且发布证据可用时直接复用，不会再次部署或改状态。
日志出现 `Compose 演示数据就绪 pending=1 processed=1 carolCopied=2` 即为就绪。
早于本次修复创建的演示卷由 demo 迁移 `V101` 把「已发布但没有发布记录」的演示模板退回未发布，
同样在启动时自动补发布；已有发布记录的模板不受影响。

## 验收

环境运行后，先跑基线检查，再跑公开接口冒烟：

```bash
./scripts/compose-baseline-check.sh     # 容器、健康、安全头、匿名暴露面、种子账号、引擎表、演示审批
node scripts/compose-demo-smoke.mjs     # 登录页、Bob 待处理/已处理、Carol 抄送与附件授权
```

`compose-baseline-check.sh` 全部通过时输出 `结果：26 通过，0 失败`；冒烟脚本成功时输出
`Compose demo OK: Bob pending=2, ended=1, Carol copied=2, attachments=1`。

### 兼容性矩阵

矩阵与判定口径见 `docs/testing/plan/compatibility-matrix.md`（#114/#117）。栈运行时：

```bash
cd web
npx playwright install chromium webkit
E2E_BASE_URL=http://127.0.0.1:9530 npm run test:e2e   # 四格 + 1440 关键页扫描
npm run test:e2e:stack                                 # 真实栈套件（含 WebKit 手机审批 smoke）
```

`E2E_BASE_URL` 指向 nginx 生产构建时不再启动 Vite dev server；不设该变量时保持原行为。
生产构建的 CSP 要求 mock 的附件直传源落在 `connect-src` 里，e2e 统一使用默认的
`http://localhost:9000`。截图与逐页控制台日志写到 `test-results/compatibility/`。

## 安全响应头

`client` 的 nginx 对每个响应加 `Content-Security-Policy`、`X-Frame-Options: DENY` 和
`X-Content-Type-Options: nosniff`（#139）。CSP 里的 `connect-src` 除了 `'self'` 还要放行浏览器
直连的对象存储源——附件上传是浏览器拿着预签名 URL 直接 `fetch PUT` 到 MinIO，不在同源路径下。
这个源由 `client` 的 `CSP_CONNECT_SRC` 提供，默认 `http://localhost:9000`，必须与 `lingshu-oa-server`
的 `S3_PUBLIC_ENDPOINT` 成对配置：

```bash
export S3_PUBLIC_ENDPOINT=https://files.example.com
export CSP_CONNECT_SRC=$S3_PUBLIC_ENDPOINT
docker compose up -d --build client
```

配置文件本体是 `web/nginx.conf.template`，`nginxinc/nginx-unprivileged` 镜像启动时用 envsubst
展开 `${CSP_CONNECT_SRC}`（沿用官方 nginx 镜像的模板机制）；nginx 自己的 `$host`、`$uri` 等变量
保持不变。改了模板要重建 `client` 镜像，容器重启不会重新生成。容器内 nginx 以非 root（uid 101）
监听 8080，宿主端口由 compose 的 `CLIENT_PORT` 映射（默认 9530）。

## 跨域

API 与客户端同源：浏览器只访问 9530，`/dev-api` 由客户端 nginx 反代到 `lingshu-oa-server:8800`。
所以 `lingshu-oa-server` 不下发任何 CORS 响应头，也没有开启 Spring 的 CORS 处理（#141）；开发态的
9530 同样经 Vite 代理访问 8800，不需要跨域。演示栈里唯一的跨源请求是附件直传 MinIO，由
`minio` 服务的 `MINIO_API_CORS_ALLOW_ORIGIN` 单独放行。

如果部署时把 API 放到另一个来源，在入口网关按受信来源配置 `Access-Control-Allow-Origin`，
不要用 `*`；也不要在控制器上加 `@CrossOrigin`，`CorsContractTest` 会因此失败。

## 重置

下面的命令删除当前 Compose 项目的所有持久数据（`postgres-data` / `redis-data` / `minio-data` /
`process-definitions`），再由 Flyway、Flowable 和演示初始化器重建。**旧版本 MySQL 的
`<项目名>_mysql-data` 卷不在新编排声明内，不会被 `down --volumes` 删除**——保留旧数据/备份与
旧版回滚材料见 `server/sql/archive-mysql/README.md`。
重置后演示审批由启动流程自动重新发布，无需额外操作。

```bash
docker compose down --volumes --remove-orphans
docker compose up -d --build --wait
```

本机实测：`down --volumes --remove-orphans` 2.1 s，`up -d --build --wait` 84.5 s
（镜像已拉取、构建层缓存命中）。冷启动还要加上首次拉取约 4.5 GB 基础镜像，以及
Maven / npm 依赖的全量下载；使用上面的镜像源时，首次构建约 110 s。

日常复用卷时，`./scripts/test-round.sh fast`（以及 `api` / `functional` phase）会在跑测试前
重置考勤测试数据（请假/加班/打卡/发放流水与 `attst` 一次性测试账号），保留演示种子；
考勤 e2e/API 用例每轮使用一次性测试用户，不再占用 `alice` 的当月空闲工作日。若仍遇到
「当月没有空闲工作日」的报错，按其提示重跑 `fast`，或执行上面的 `down --volumes` 彻底重置。

### 容器非 root 与旧卷权限（#535）

`client` 的 nginx 使用 `nginxinc/nginx-unprivileged:1.31-alpine`，以非 root（uid 101）监听容器内
`8080`，宿主端口仍映射到 `CLIENT_PORT`（默认 `9530`）。

`minio` 以 Bitnami 镜像的非 root 用户 `1001:0` 运行，数据挂载点是镜像声明的
`/bitnami/minio/data`（镜像内权限 `0:0 775`，uid 1001、gid 0 可写）。新建的命名卷首次挂载会继承
该目录权限，无需手工处理。

**旧版本（MinIO 以 root 运行、数据挂在 `/data`）留下的 `minio-data` 卷**及其中的对象属于 root，
直接升级后 MinIO 会因无法写入 `/bitnami/minio/data` 启动失败。保留演示数据时先停栈并把属主改成
`1001:0`（卷名带 Compose 项目前缀，以仓库目录名 `lingshu-oa` 为例，可用 `docker volume ls` 确认）：

```bash
docker compose down
docker run --rm --user 0:0 -v lingshu-oa_minio-data:/bitnami/minio/data --entrypoint chown \
  bitnamilegacy/minio:2025.7.23-debian-12-r5@sha256:6dabb4a2088c9a79908de3bc05f4586c23ad2182c8908e7e3acbf61c1467fb20 -R 1001:0 /bitnami/minio/data
docker compose up -d --build --wait
```

不需要保留演示数据时，直接执行下面「重置」里的 `down --volumes --remove-orphans` 即可。

## 数据与地址

- `postgres-data` 保存业务与 Flowable 表及扩展数据（挂载点 `/var/lib/postgresql/data`）；
  `redis-data` 保存本地缓存；`minio-data` 保存附件
  （挂载点 `/bitnami/minio/data`，MinIO 以 `1001:0` 运行）；
  `process-definitions` 保存模板流程 zip（发布时写入，容器内用户 `app` 需要可写）。
  旧 MySQL 数据卷 `<项目名>_mysql-data` 保留在宿主机，不由此编排管理。
- 后端容器通过 `http://minio:9000` 访问对象存储。浏览器使用 `http://localhost:9000` 访问预签名 URL。
  MinIO 不实现 `PutBucketCors`（`mc cors set` 返回 `NotImplemented`），跨域由 `minio` 服务的
  `MINIO_API_CORS_ALLOW_ORIGIN=http://localhost:9530` 放行；实测 `OPTIONS` 预检返回 204 且带
  `Access-Control-Allow-Origin: http://localhost:9530`。
- Compose 中的密码和 MinIO 凭据只用于本地演示，不要用于部署环境。
- `lingshu-oa-server` 的健康检查探测 `/actuator/health/readiness`，该路径与 `/actuator/health` 一样在匿名白名单内
  （只放行 health 端点及其分组，不开放其他 actuator 端点，且 `show-details: never` 不返回明细）。
  就绪分组由 Spring Boot 的 `readinessState` 决定：只有 `ApplicationReadyEvent` 之后才返回
  `{"status":"UP"}`，因此 Flyway 迁移、Flowable 建表和演示审批播种（`DemoScenarioSeeder` 等
  `ApplicationRunner`）完成后容器才会变 healthy；未就绪时返回 503，`curl --fail` 判定失败。
  `docker compose up --wait` 因此会等到后端真正可用再返回，`client` 的 `service_healthy` 依赖也才有意义。
  基线验收仍可用聚合健康端点 `/actuator/health`。
