# 服务端落成 controller-service-repository-mapper 四层且数据访问统一 MyBatis-Plus 与 MyBatis

#444。服务端现状：49 个 controller、40 对 service 接口+Impl 与 22 个单类 service、63 个
`BaseMapper` 接口（32 个 XML）。数据访问入口不唯一：22 个 Impl `extends ServiceImpl`（另有
20 个接口 `extends IService`），40 个 service 文件直接注入 Mapper，service 层构造 Wrapper
136 处（非 service 主代码另有 73 处），2 处 controller 直调 Mapper，73 处调用依赖 `IService`
继承来的通用方法；`process` 4 个类与 `server/demo` 4 个 Seeder 走 `JdbcTemplate`
（`oa_process_cc`/`oa_process_cc_rule` 还没有实体与 Mapper）。层次边界只能靠自觉，无法机械守卫。

决定：

- **四层**：controller → service（含 `application`/`approval`/`attachment`/`cc`/`pending`/`read`
  等承担 service 职责的类）→ repository → mapper。controller 只做传输适配与响应组装；业务规则、
  状态机与事务留在 service/application；repository 是唯一访问持久化的入口；mapper 只保留
  `BaseMapper<T>` 与自定义 SQL（XML 优先）。
- **Repository 形状**：每个 Mapper 对应一个 `<domain>.repository.XxxRepository`，`@Repository`
  注解并直接 `extends CrudRepository<XxxMapper, Xxx>`（MyBatis-Plus 3.5.19
  `com.baomidou.mybatisplus.spring.repository.CrudRepository`，带 `@Autowired protected M baseMapper`），
  不设接口/Impl；Mapper 接口与 XML 的现名、现包与扫描配置不动（Repository 是普通 Spring bean，
  由启动类组件扫描发现）。1 mapper ↔ 1 repository，不按聚合合并，不 repo 调 repo。不继承
  `BaseMapper` 的只读跨表 Mapper（如 `AuditOperatorMapper`、`LoginUserSnapshotMapper`、
  `OnlineSessionUserMapper`、`NoticeUserMapper` 与新增的 process 跨表读 Mapper）用普通
  `@Repository` 类（不继承 `CrudRepository`）包装，同样只暴露语义方法。Repository 只返回
  实体/Optional/`IPage`/读模型，不做业务判断、不抛 201 命名拒绝；`@Transactional` 不加在
  Repository/Mapper。
- **Service 形态**：保留现有「接口+Impl」与「具体单类」两种形态，不强行接口化；Impl 去掉
  `ServiceImpl`/`IService` 继承，改构造注入 Repository，不再注入 Mapper。73 处外部通过
  `IService` 通用方法的调用收成显式 service 方法或由调用方改经 Repository；跨模块已有的公开
  方法名与签名（如 `SysUserService.getById/listByIds`、`AttachmentService`）保持不变。跨模块
  依赖边与端口缝本波不重排，`ArchitectureTest` 的模块 DAG 不变。
- **Wrapper 收口**：`Wrapper`/`LambdaQueryWrapper`/`QueryWrapper`/`LambdaUpdateWrapper` 不得
  出现在 `repository` 包之外；service 不再构造 Wrapper（约 209 处搬迁）。service 可调用
  `CrudRepository` 继承来的无 Wrapper 通用方法（`getById`/`getOptById`/`save`/`updateById`/
  `removeById`/`listByIds`/`saveBatch` 等），条件查询/分页/锁读封装为 Repository 语义方法。
  `IPage`/`Page` 允许保留在 repository/service/controller 边界，HTTP 响应形状零变化。
  `@BackofficeCheck`/`@SafeCheck`/`@OperLog` 保持在 controller 方法上。
- **统一 MyBatis-Plus + MyBatis，禁用 `JdbcTemplate`**：生产应用代码（`process` 4 个类与
  `server/demo` 4 个 Seeder）清零 `JdbcTemplate`；`db.migration` 的 `Connection/Statement` 与
  测试夹具的 `JdbcTemplate` 豁免；`HikariMonitorReader` 的 `DataSource.unwrap` 只读池指标不是
  SQL 访问，保留。`process` 的跨表读按 hr/expense/schedule/kb 既有「本域自建只读 Mapper」先例
  迁入新 XML Mapper + Repository（每条显式存活过滤，ADR 0050）；`oa_process_cc`/
  `oa_process_cc_rule` 在 `lingshu-oa-model` 新增实体并在 `process.mapper` 新增 `BaseMapper` +
  XML（表结构不动、无迁移）；`demo` 在 server 模块新建 `demo.mapper`/`demo.repository` + XML +
  `DemoMapperConfiguration`，SQL 原样搬入。新写 SQL 一律 XML（路径已匹配
  `classpath*:com/lautung/lingshu/oa/*/mapper/xml/*.xml`），现有 23 个注解 SQL 不借机改写。
- **ArchUnit 门禁**：新增规则并随波次逐域收紧（未迁移域整域白名单，只减不增）：controller 不得
  依赖 mapper/repository；除 `..repository..`/`..mapper..`/`..config..` 与 `framework` 外业务包
  不得依赖 mapper 接口；Wrapper 不得出现在 `..repository..` 外；禁止 `extends ServiceImpl`/
  `implements IService`；生产类不得依赖 `JdbcTemplate`/`JdbcClient`；repository 不得依赖
  controller/service/application 且 `XxxRepository` 必须落 `..repository..`。每条规则带
  「合成违规类必红」的反向自测。
- **迁移方式**：纯结构重构、行为零变化，HTTP/DB 契约、状态机、并发/事务与响应形状全部不变；
  分波逐模块，每模块一个独立 PR（draft 创建、verify 绿转 `ready_for_review`，指向 `dev`）与
  可独立验证的提交。样板波 `config` → `notice`（钉住去 `IService` 继承与只读 Repository 两种
  形状），之后 `dict` → `audit` → `monitor` → `attendance` → `hr` → `expense` → `schedule`
  → `kb` → `auth` → `process` → `demo Seeder`。每波 DoD：Repository 建齐、该域 mapper/Wrapper
  调用清零、`ServiceImpl`/`IService` 去除、通用方法收口、模块单测改 `mock(Repository)`、
  `./scripts/verify.sh` 全绿、更新 `docs/agents/server-modules.md`、收紧 ArchUnit 白名单。
  合同测试原样不动；`process` 波与 `demo` 波因含新写/搬移 SQL，额外本地起栈跑
  `./scripts/test-round.sh fast`。文档更新随样板波 PR：`CODING_STANDARDS.md`（四层一行 + 指向
  ADR/ArchUnit）、`docs/agents/server-modules.md`、`docs/agents/testing.md`（service 单测 mock
  Repository）；`GLOSSARY.md` 不改（Repository 是实现结构，不是领域概念）。

考虑过的替代方案：

- **保留 `ServiceImpl`/`IService` 继承，只加文档约定**（否决）：数据访问入口仍多，通用 CRUD
  继续从接口外泄，无法用 ArchUnit 机械守卫；四层边界也就只是口头约定。
- **自造 Repository 接口 + Impl**（否决）：MyBatis-Plus 3.5.19 已有
  `CrudRepository<M extends BaseMapper<T>, T>` 现成基类；再套一层接口只会增加样板和文件数，
  且项目里单类 service 形态已存在。
- **引入 Spring Data JPA 或换掉 MyBatis**（否决）：与现有 MyBatis-Plus、手写 XML、
  `@TableLogic` 存活过滤、数据范围 wrapper/XML 与慢 SQL 拦截体系冲突；ADR 0062 已定单数据源，
  ADR 0012/0019 的写入与 Flowable 端口也不以换 ORM 为目标。
- **按聚合合并 Repository 或允许 repo 调 repo**（否决）：现有 63 个 mapper 按表组织，一一对应
  最直观，合并会让职责与 mapper 失配；repo 调 repo 会产生隐式事务/入口歧义。
- **继续允许 `JdbcTemplate` 做跨表小读**（否决）：跨表只读在 hr/expense/schedule/kb 已有本域
  只读 Mapper 先例，显式存活过滤可审查；用户要求数据访问统一 MyBatis-Plus 与 MyBatis，保留
  第二条 JDBC 路径等于保留没受 `@TableLogic` 拦截器保护的另一扇门。
- **借机把 23 个注解 SQL 全搬 XML、统一 service 接口化、重排跨域依赖**（否决）：混入无关改动，
  违背「纯结构重构、行为零变化」与单一主题纪律（`CODING_STANDARDS.md:38`）。
- **一次性全仓改造**（否决）：63 个 mapper、49 个 controller、91 个合同测试；单次 PR 不可评审
  不可回滚。分波后每个模块都能独立跑 `verify.sh` 与合并回滚。

后果：

- 每个业务域新增 `repository` 包；service/application/approval 等构造注入 Repository，模块单测
  改为 mock Repository（约 15/82 个模块单测受影响，7 个 mock Mapper + 反射 `baseMapper` 的
  必改）；`docs/agents/testing.md:81-84` 的 mock Mapper 约定随之更新。
- `auth` 波次把 73 处 `IService` 通用方法外泄收成显式方法（跨模块签名不变），`process` 波次
  清零 `JdbcTemplate` 并新增两张表实体与只读 Mapper（无表结构迁移）；`demo` 波次新增
  `DemoMapperConfiguration`，SQL 文本不变。
- `ArchitectureTest` 从只管模块 DAG 扩到层内规则；未迁移域白名单逐波删除，最终归零。任何新
  代码（不受白名单保护）从样板波起直接受规则约束。
- 风险：`CrudRepository` 依赖 `@Autowired protected baseMapper`，Repository 类必须被 Spring
  扫描到（`@Repository`）；不继承 `BaseMapper` 的只读 Mapper 需要所在模块的
  `MapperConfiguration` 调整 `markerInterface`（如 `process` 当前为 `BaseMapper.class`）；
  手写 XML 不吃 `@TableLogic`，新增 XML 必须显式存活过滤并补护栏测试（ADR 0050）；H2 合同测试
  不能替代真栈验证，故 `process`/`demo` 波追加 `./scripts/test-round.sh fast`。

Related: #444（父 issue 与波次票 #445–#457）、ADR 0019（Flowable 读证据收进 ApprovalEngine
端口）、ADR 0050（手写 XML 存活过滤）、ADR 0062（单数据源）、ADR 0075（业务单据生命周期
module，否决 ServiceImpl 继承链承载生命周期）、ADR 0076（pending 内部边界）、ADR 0079（模块
分层 DAG）、`CODING_STANDARDS.md`、`docs/agents/server-modules.md`、`docs/agents/testing.md`。
