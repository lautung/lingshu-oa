# 灵枢办公（Lingshu OA）

[![CI](https://github.com/lautung/lingshu-oa/actions/workflows/ci.yml/badge.svg?branch=dev)](https://github.com/lautung/lingshu-oa/actions/workflows/ci.yml)
[![License: Apache-2.0](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)

**一句话：** 灵枢办公是一套面向中小团队的开源协同办公与工作流平台——工作台、办事、业务与后台一体，审批跑在 Flowable 8 上，开箱即用。

| 我想…         | 去哪                                                                     |
| ------------- | ------------------------------------------------------------------------ |
| 本地一键体验   | `docker compose up --build`，见[快速开始](#快速开始)                     |
| 读懂领域与边界 | [GLOSSARY.md](GLOSSARY.md) 与 [架构决策记录](docs/adr/)                  |
| 生产部署       | [部署要求](#生产部署)与 [安全策略](SECURITY.md)                          |
| 参与贡献       | [贡献指南](CONTRIBUTING.md)                                             |

## 产品定位

灵枢办公把「个人的事」与「后台的配置」放在同一个桌面优先的外壳里：员工在工作台看到现在该做什么，在办事面发起与处理审批，在业务面管理人事、考勤与报销；管理员在后台授予组织、角色与页面权限，并通过监控与工具维护运行状态。手机全面响应式，审批主链路可在手机上完成。

## 能力清单

| 一级模块 | 内容 |
| -------- | ---- |
| 工作台 | 登录落点：待处理数、近期审批量、公告，回答「现在有什么事」 |
| 办事 | 审批五种列表（发起 / 待处理 / 已处理 / 已发起 / 抄送我的）、我的考勤、我的报销；登录即有 |
| 业务 | 人事管理、考勤管理、报销管理三个业务域，按后台权限授予 |
| 系统管理 | 用户、角色、岗位、部门、菜单、通知公告、审计日志、审批设置、审批实例 |
| 系统监控 | 在线用户、登录日志、操作日志、任务执行记录、服务状态 |
| 系统工具 | 接口文档（OpenAPI / Swagger UI）与审批模板表单构建 |

产品级的两块自研能力：

- **抄送**：抄送人在规则命中时获得知情访问，可看表单、流转记录与附件，但不进入待处理队列、不能审批。规则存在业务表、不写进 BPMN，`TASK_CREATED` 监听器与引擎事务协同，`task_id` 提供幂等边界。
- **审批附件直传**：附件挂在审批实例上、独立于动态表单，浏览器经预签名 URL 直传私有 S3 兼容桶；下载前按发起人/审批人/抄送人身份校验。

## 架构

```mermaid
flowchart LR
  Browser["Web 客户端\nVue 3 / TypeScript"]
  API["lingshu-oa-server\nSpring Boot 4.2"]
  DB[("PostgreSQL 16 + pgvector\n业务表由 Flyway 管理")]
  Engine[("Flowable 8\nACT_* / FLW_*")]
  Redis[("Redis\n权限缓存")]
  OSS[("S3 兼容对象存储\n本地 MinIO")]

  Browser -->|"/dev-api · token"| API
  API --> DB
  API --> Engine
  API --> Redis
  Browser -->|"预签名直传"| OSS
  API -->|"登记元数据 · 临时下载凭证"| OSS
```

办事与后台共用一个客户端外壳，侧栏按权限显示。流程定义通过 zip 上传并保存到可配置的外部目录；流程文件不进附件桶。架构与并发/事务/缓存边界的细节见[架构说明](docs/architecture/审批并发与事务边界.md)与[可观测性](docs/architecture/observability.md)。

## 模块总览

后端是 15 个按领域切分的 Maven 模块（`server/`）：

| 模块 | 职责 |
| ---- | ---- |
| `lingshu-oa-server` | 启动与装配：控制器、配置、Flyway PostgreSQL 迁移基线、流程资源 |
| `lingshu-oa-common` | 无业务依赖的共享工具与结果类型 |
| `lingshu-oa-model` | 实体、值对象与 DTO |
| `lingshu-oa-framework` | Web 基础设施：全局异常、`Result`、MyBatis、可观测性接入 |
| `lingshu-oa-security` | 认证授权、过滤链、数据范围、会话登记与吊销 |
| `lingshu-oa-auth` | 用户、角色、菜单、岗位、部门与权限装配 |
| `lingshu-oa-process` | 审批实例、模板发布、抄送、待处理读模型 |
| `lingshu-oa-notice` | 公告广播、已读回执与富文本消毒 |
| `lingshu-oa-audit` | 操作日志与登录日志 |
| `lingshu-oa-dict` | 字典 |
| `lingshu-oa-config` | 系统参数与注册开关 |
| `lingshu-oa-monitor` | 在线会话、服务状态与任务执行记录 |
| `lingshu-oa-storage` | 对象存储端口与预签名 |
| `lingshu-oa-attendance` | 考勤组、班次、日历与假期账本 |
| `lingshu-oa-coverage-report` | JaCoCo 聚合报告（非运行时模块） |

前端是单个**深模块**工作区（`web/`）：`request/`（传输、续期、失败分类）、`list/`（列表读与写后刷新）、`shell/`（外壳、标签、面包屑、菜单搜索）、`config/`（页面授予与分配会话）、`recognition/`（进入身份）各自拥有唯一 owner，页面只做接线。模块接口清单见[客户端模块地图](docs/agents/client-modules.md)与[服务端模块地图](docs/agents/server-modules.md)。

## 快速开始

装好 Docker Compose 后，在仓库根目录：

```bash
docker compose up --build
```

浏览器打开 <http://localhost:9530>。演示账号密码均为 `111111`：

| 用户名  | 用途           |
| ------- | -------------- |
| `admin` | 配置与办事     |
| `alice` | 发起审批       |
| `bob`   | 查看并处理待办 |
| `carol` | 查看抄送       |

演示数据包含 Bob 的待处理与已结束审批、Carol 的抄送记录，以及一条带附件元数据和文件的审批。重置演示数据：

```bash
docker compose down --volumes --remove-orphans
docker compose up --build
```

编排数据库为 PostgreSQL 16 + pgvector（`compose.yaml` 的 `postgres` 服务，`postgres-data` 卷）；`down --volumes` 只清理当前项目的 PostgreSQL/Redis/MinIO/流程卷，不会删除宿主机上保留的旧版 MySQL `mysql-data` 卷。旧 MySQL 迁移/回滚材料见 [server/sql/archive-mysql/README.md](server/sql/archive-mysql/README.md)。完整的服务与端口、数据库初始化、Compose 卷名注意事项见[本地启动](docs/development/local-dev.md)与[Compose 演示说明](docs/development/compose-demo.md)。

## 生产部署

生产与演示编排分离。生产环境需要：

- 启用 `prod` profile，关闭演示种子数据（`demo` profile 只在演示栈启用）；
- 通过环境变量注入至少 64 字节的 `JWT_SECRET`，不使用任何弱默认值；
- 对象存储的浏览器直传源与服务端 `S3_PUBLIC_ENDPOINT` 成对配置，并与 CSP `connect-src` 一致（[ADR 0026](docs/adr/0026-安全响应头由nginx模板施加且CSP只放行必要源.md)、[ADR 0027](docs/adr/0027-服务端不接跨源且客户端经同源代理访问API.md)）；
- 为容器设置资源上限、健康检查（`/actuator/health`）与日志轮转；
- 流程定义目录（`LINGSHU_OA_PROCESS_DEFINITION_DIR`）挂到跨重建保留的可写卷。

安全响应时限与范围见[安全策略](SECURITY.md)，运行时的健康探活与结构化日志见[可观测性](docs/architecture/observability.md)。

## 质量门禁

提交前跑一条命令：

```bash
./scripts/verify.sh
```

它执行客户端 `npm run verify`（lint、类型检查、格式、Markdown 相对链接、模块地图、文档结构、旧品牌词零容忍、shell、合同断言、测试工具对齐、门禁自测、安全扫描报告转义自测、Vitest）与服务端 `mvn -pl lingshu-oa-server -am test`（单元、合同与 ArchUnit 分层测试）。

五类测试（功能、接口、性能、安全、兼容性）的方案在 [docs/testing/plan.md](docs/testing/plan.md)，用例与阈值在 [docs/testing/plan/](docs/testing/plan/)，结论与缺陷账本在 [docs/testing/report.md](docs/testing/report.md)。干净环境一键复跑用 `./scripts/test-round.sh all`。CI 在 draft PR 期间不触发，转正后按 [ADR 0070](docs/adr/0070-PR门禁按draft态触发且镜像构建归主栈回归.md) 开跑。

覆盖率是**可报告、不卡红**的指标：不设阈值，只写进 CI 的 job summary 并上传 HTML artifact。当前基线：客户端行 88.1% / 分支 79.8%（`web/coverage/coverage-summary.json`，1229 个单测），服务端行 93.3% / 分支 79.1%（352 个类，lines 8014/8590、branches 3324/4200，1131 个测试）。

```bash
# 客户端：Vitest 覆盖率，报告在 coverage/
npm --prefix web run coverage

# 服务端：JaCoCo 聚合，报告在 lingshu-oa-coverage-report/target/site/jacoco-aggregate/
mvn -f server/pom.xml test

# 两端一起跑并打印汇总
./scripts/coverage.sh
```

## 本地开发

后端需要 JDK 21 与本机 PostgreSQL（默认 `jdbc:postgresql://localhost:5432/lingshu_oa`，账号/口令 `lingshu`/`lingshu`；容器内 `shared_preload_libraries=pg_stat_statements` 与 `timezone=Asia/Shanghai`，初始化见[本地启动](docs/development/local-dev.md)）：

```bash
cd server/lingshu-oa-server
mvn -DskipTests install
java -jar target/lingshu-oa-server.jar
```

前端（代理 `/dev-api` → `http://localhost:8800`）：

```bash
cd web
npm install
npm run dev
```

协作与工程约定的完整入口见 [AGENTS.md](AGENTS.md)；命令与测试分层见[测试文档](docs/agents/testing.md)。

## 社区

- 参与贡献前请阅读 [贡献指南](CONTRIBUTING.md) 与[贡献者公约](CODE_OF_CONDUCT.md)。
- 安全漏洞请走[私密漏洞报告](SECURITY.md)，不要开公开 issue。
- 使用 [Apache License 2.0](LICENSE) 发布。

## 文档导航

- [本地启动与数据库](docs/development/local-dev.md)
- [Compose 演示与种子数据](docs/development/compose-demo.md)
- [生产部署](docs/deployment/production.md)
- [架构与并发/事务边界](docs/architecture/审批并发与事务边界.md)
- [企业级 OA 蓝图 2.0](docs/architecture/企业级OA蓝图2.0.md)（各 ADR 的章节锚点）
- [可观测性](docs/architecture/observability.md)
- [测试方案](docs/testing/plan.md)与[测试报告](docs/testing/report.md)
- [架构决策记录](docs/adr/)与[领域词汇](GLOSSARY.md)
- [客户端模块地图](docs/agents/client-modules.md)与[服务端模块地图](docs/agents/server-modules.md)
