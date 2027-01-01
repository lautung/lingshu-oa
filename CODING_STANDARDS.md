# 代码审查标准（Coding Standards）

本文件面向代码审查阶段（`code-review`），聚焦静态门禁无法替代的**判断型约定**；语法格式、无用 import、未定义 `--ls-*` 设计令牌、空组件块、共享组件块序与 `defineProps` 解构、`v-html` 单点边界、旧品牌词、ArchUnit 分层、MyBatis `ESCAPE` 语法与合同一致性由 `./scripts/verify.sh` 与 CI 自动守卫，不在本文重复。

详细地图与参考请按需查阅：

- 前端模块与状态机边界：[客户端模块地图](docs/agents/client-modules.md)
- 服务端分层与安全过滤链：[服务端模块地图](docs/agents/server-modules.md)
- 视觉与双轨外壳约束：[ADR 0078](docs/adr/0078-双轨外壳命令面板与精密协同视觉体系.md)
- 贡献流程与领域词表：[CONTRIBUTING.md](CONTRIBUTING.md)、[GLOSSARY.md](GLOSSARY.md)
- 测试命令与服务端坑点：[docs/agents/testing.md](docs/agents/testing.md)

## 前端（`web/`）

- **逻辑与视图分离**：领域投影、列表查询构造、展示文案（如列表页副标题/状态文案表）、提交恢复状态机与权限判定必须留在领域模块（`src/work/`、`src/config/`、`src/notice/`、`src/profile/`、`src/auth/`）中；`.vue` 页面只负责模板布局与局部交互绑定。
- **跨页样式与原语复用**：通用页面布局优先复用 [page-primitives.scss](web/src/styles/page-primitives.scss) 排版原语及 [PageHeader.vue](web/src/components/PageHeader.vue)、[DataCard.vue](web/src/components/DataCard.vue)；当 2 个以上页面出现相同结构块（如监控 KPI 行、筛选栏）时抽离到全局原语而非复制 scoped SCSS。
- **颜色与暗色模式兼容性**：业务视图与共享组件统一使用 [tokens.css](web/src/styles/tokens.css) 的 `var(--ls-*)` 与 `--el-*` 语义变量，确保 `html.dark` 切换后对比度完整；固定深色品牌面板（登录/注册左栏与锁屏聚焦遮罩）属于有意设计的暗色表面例外。
- **Vue 3.5+ 组合式约定**：纯标量高频更新状态使用 `shallowRef`；仅注册并保留实际被引用的内置图标（[shell-icons.ts](web/src/shell/shell-icons.ts)）。共享组件（`src/components/`、`src/richtext/`）的块顺序与 `defineProps` 解构由 ESLint 强制。
- **测试定位与无障碍名称稳定**：重构页面模板时，确保按钮无障碍名称与严格模式文本定位不因装饰性首字母徽标、重复「返回」按钮或冗余同名摘要卡片而产生歧义（同一页头不叠加 `show-back` 与同名「返回」按钮）。

## 服务端（`server/`）

- 维持 15 个领域模块划分与 `ArchitectureTest` 分层约束：Controller 只做传输层适配与响应组装，业务规则与并发兜底（乐观锁、唯一约束冲突、权限失效清理）收拢在模块服务内部。
- **四层架构（ADR 0086）**：`controller → service（含 application/approval 等承担 service 职责的类）→ repository → mapper`。持久化只经 `<domain>.repository.XxxRepository`（`@Repository extends CrudRepository<XxxMapper, Xxx>`，不设接口/Impl）；`Wrapper` 只在 `repository` 包内，service 只调用 Repository 语义方法与 `CrudRepository` 继承的无 Wrapper 通用方法；`@Transactional` 留 service，生产类禁用 `JdbcTemplate`/`JdbcClient`。层边与未迁移域整域白名单（只减不增）由 `ArchitectureTest` 机械守卫，规则清单见 ADR 0086。
- 合同与回归语义以 [服务端模块地图](docs/agents/server-modules.md) 及相关 ADR 为准。
- **手写 MyBatis XML**：查询必须显式带存活过滤（ADR 0050；`OaProcessMapper.xml` 统一 `<include refid="approvalRowLiveness"/>`），参数绑定一律使用 `#{}`，禁止 `${}` 拼接 SQL。
- **校验先于写**：201 业务拒绝全部落在任何持久化写入之前（ADR 0068）；静态入参形状由 DTO `@Valid` 拦截，领域与状态判定留 service（ADR 0033）。
- **同一判定只有一个 owner**：同一业务可用性/权限/状态判定（如审批模板「可发起」）必须收口在一个函数，列表、详情、发起等所有路径共用；列表的轻量读可以省略重计算（如 zip 摘要），但不得省略与写入路径一致的关键门槛（如发布记录 `deploymentId` 非空），否则会出现「列表显示可发起、实际发起 201」。
- **公共字段时间走 handler（ADR 0031）**：`create_time` / `update_time` 由 `CommonFieldsMetaObjectHandler` 在实体落库时填写；repository/service 不手写 `new Date()` 或 `setCreateTime` / `setUpdateTime` 写这两列。手写 XML insert 需要时间列时，改走实体 `save`（或由 handler 提供同刻时间），不要另造一套时钟。

## 并发与事务（PostgreSQL `READ COMMITTED` + 显式行锁）

- **锁获取顺序一致**：凡 `@Transactional` 写路径新增 `SELECT ... FOR UPDATE`，必须核查触达同一对表的**所有**写路径（含 `UPDATE`/`DELETE` 与批次收口），确保按同一全局顺序获锁（例如 `oa_process` → `oa_process_add_sign_task`），消除反向锁环。
- **先锁定再判定**：在依赖行锁串行化并发写的事务中，`SELECT ... FOR UPDATE` 应作为事务内的**第一条** DB 查询；PostgreSQL `READ COMMITTED` 虽按语句取新快照，但先锁定目标行可保证后续判定基于获锁后的最新行，避免并发对手重复推进。唯一键冲突后同一事务会进入 aborted 状态，必须用 `SAVEPOINT`/`ROLLBACK TO` 或独立新事务（`REQUIRES_NEW`）恢复（#639 T03 起）。
- **H2 盲区**：合同测试运行在 H2（`READ COMMITTED`），绿灯只证明行锁互斥，不替代真实 PostgreSQL 的并发/幂等合同；涉及锁序、唯一冲突、并发推进的改动必须用 `make db-integration`（真实 PostgreSQL Testcontainers）验证。

## 测试与变更纪律

- **测试打在公开接缝**：通过公开端口/HTTP 契约断言可观察行为，不耦合内部实现；新增或收紧断言先证实红灯再转绿。
- **列表断言定位到行，不假设在第 1 页**：列表按创建时间倒序、默认 10 条/页，多轮造数后本轮新建的行会落到后面。`web/tests/e2e-stack` 里用 `rowAcrossPages(page, 文本, 页数, 窄化谓词)` 定位；同一文本能命中多行（`A` 与 `A二次`）时用第 4 个参数收窄。只写 `.el-table__row` + `hasText` 的断言在数据量上去后会稳定转红。
- **单一主题**：一个 issue / ADR 独立成提交，不夹带无关重构。
