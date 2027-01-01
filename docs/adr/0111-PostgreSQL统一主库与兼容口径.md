# PostgreSQL 统一主库与兼容口径

#639：OA 全项目由 MySQL 8.4 单向迁移至 PostgreSQL 16 + pgvector，作为业务与后续检索共用的
唯一主库。切库决定已在 #639 规格定案；本 ADR 记录迁移后的运行口径与「看似多余的 NULLS LAST /
LOWER() / 表达式索引」背后的旧 MySQL 语义对齐取舍，避免后来者当成噪音改回去。

## 决定

- **唯一运行库**：PostgreSQL 16（`pgvector/pgvector:0.8.1-pg16`，启用 `pgvector`、`pg_trgm`、
  `pg_stat_statements`）承载全部业务表与 Flowable 引擎表；Redis、MinIO 保留；旧 MySQL 迁移与
  压测脚本归档到 `server/sql/archive-mysql/` 与 `perf/ops/archive-mysql/`，编排不再声明
  `mysql-data` 卷。回滚走匹配的旧编排/旧镜像/旧提交 + 旧数据卷；存在真实业务数据时按 #666
  另定迁移方案，不默认搬迁或删除原库。
- **可空时间列倒序 NULL 排最后**：旧 MySQL 的降序把 NULL 排最后，PostgreSQL 默认 `DESC` 是
  NULLS FIRST。可空时间列的列表倒序统一写 `DESC NULLS LAST`（审批列表、公告管理列表、登录/
  操作日志、审批账本最近动作、报销 `submit_time`、考勤流水、加签任务），不再混用
  `CASE WHEN col IS NULL THEN 1 ELSE 0 END`。V3 把列表分页依赖的索引改为与查询顺序一致的
  `(…, create_time DESC NULLS LAST, id DESC)`：升序索引反向扫描对应 NULLS FIRST，支撑不了
  NULLS LAST；EXPLAIN 实测 20 万行从约 20ms 全量排序回到 0.1ms 以内索引扫描。
- **用户名大小写不敏感，其余文本唯一键区分大小写**：旧 MySQL 默认排序规则让
  `sys_user.username` 的唯一约束与等值比较都不区分大小写。V3 删除 `uk_sys_user_username`，
  建 `UNIQUE (LOWER(username))` 表达式唯一索引；登录（`findByUsername`）、建号/改名查重
  （`existsByUsernameExcluding`）与按用户名批读（`listByUsernames`）统一按 `LOWER(username)`
  匹配。登录审计按相同规则回读用户和部门，保留提交的用户名拼写。账号保留原始大小写显示，NULL 仍不冲突（软删让位继续可用）。`sys_dict_type.dict_type`、
  `sys_config.config_key` 等其余文本唯一键是代码常量或业务编号，保持 PostgreSQL 默认区分
  大小写；若 #666 导入真实数据出现命中冲突再单独处理。
- **时间范围入参绑定解析后的 JDBC Timestamp**：列表 API 的 `createTimeBegin/End` 保持字符串
  入参，统一经 `TimestampParam` 解析；Mapper 与 Repository 的判空基于解析后的 Timestamp，
  空白字符串按未传处理，日期与日期时间严格校验，非法日期和 24 点均返回业务码 201。
- **生产数据库角色分离**。管理员预装扩展，受限角色 `lingshu_app` 负责业务访问和建表迁移。
  备份保留对象属主，已有卷的切换步骤见[生产部署](../deployment/production.md)。

## 考虑过的替代

- **`citext` 扩展列**：登录/查重代码几乎不用改，但依赖扩展可用与列类型变更，现有
  `LOWER(...) LIKE` 搜索仍需显式写；表达式唯一索引无扩展依赖、行为更透明。
- **写入侧统一转小写**：无迁移且普通索引可用，但改变用户可见的用户名大小写，已有数据还需回填。
- **保留 `CASE WHEN col IS NULL THEN 1 ELSE 0 END`**：语义正确，但表达式排序无法利用索引，
  每页都会全量排序。
- **接受 PostgreSQL 默认（NULLS FIRST / 区分大小写）**：无创建时间的历史行会被顶到第一页，
  登录与查重口径突然变严格，与「保持现有接口与业务流程」的迁移目标冲突。

Related: #639、#667、#666；ADR 0031、0045、0086。
