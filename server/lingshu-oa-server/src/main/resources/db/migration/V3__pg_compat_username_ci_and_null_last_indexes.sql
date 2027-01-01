-- PostgreSQL 兼容口径（#639 review，ADR 0111）：
--
-- 1) 用户名大小写不敏感：旧 MySQL 默认排序规则让 sys_user.username 的唯一约束与等值比较
--    都不区分大小写；PostgreSQL 默认区分。改为 LOWER(username) 表达式唯一索引：保留原始
--    大小写显示，登录/查重/批读统一按 LOWER(username) 匹配；NULL 不冲突（继续兼容软删把
--    username 置空让位）。其余文本唯一键（dict_type、config_key 等）是代码常量/业务编号，
--    保持 PostgreSQL 默认区分大小写。
ALTER TABLE sys_user DROP CONSTRAINT uk_sys_user_username;
CREATE UNIQUE INDEX uk_sys_user_username_ci ON sys_user (LOWER(username));

-- 2) 可空时间列倒序统一 DESC NULLS LAST（旧 MySQL 降序把 NULL 排最后）。ASC 索引的反向扫描
--    对应 DESC NULLS FIRST，无法支撑 NULLS LAST；把列表分页依赖的索引改成与查询顺序一致的
--    形状，避免每页退化为全量排序（EXPLAIN 实测 20 万行 ~20ms → <0.1ms）。
DROP INDEX idx_oa_process_user_create_time;
CREATE INDEX idx_oa_process_user_create_time
  ON oa_process (user_id, create_time DESC NULLS LAST, id DESC);

DROP INDEX idx_oa_process_record_process;
CREATE INDEX idx_oa_process_record_process
  ON oa_process_record (process_id, action_type, create_time DESC NULLS LAST, id DESC);

DROP INDEX idx_oa_process_add_sign_assignee;
CREATE INDEX idx_oa_process_add_sign_assignee
  ON oa_process_add_sign_task (assignee_id, status, create_time DESC NULLS LAST, id DESC);

DROP INDEX idx_oa_notice_create_time;
CREATE INDEX idx_oa_notice_create_time
  ON oa_notice (create_time DESC NULLS LAST, id DESC);

DROP INDEX idx_sys_login_log_create_time;
CREATE INDEX idx_sys_login_log_create_time
  ON sys_login_log (create_time DESC NULLS LAST, id DESC);

DROP INDEX idx_sys_login_log_dept_id_create_time;
CREATE INDEX idx_sys_login_log_dept_id_create_time
  ON sys_login_log (dept_id, create_time DESC NULLS LAST, id DESC);

DROP INDEX idx_sys_login_log_user_id_create_time;
CREATE INDEX idx_sys_login_log_user_id_create_time
  ON sys_login_log (user_id, create_time DESC NULLS LAST, id DESC);

DROP INDEX idx_sys_oper_log_create_time;
CREATE INDEX idx_sys_oper_log_create_time
  ON sys_oper_log (create_time DESC NULLS LAST, id DESC);

DROP INDEX idx_sys_oper_log_dept_id_create_time;
CREATE INDEX idx_sys_oper_log_dept_id_create_time
  ON sys_oper_log (dept_id, create_time DESC NULLS LAST, id DESC);

DROP INDEX idx_sys_oper_log_oper_id_create_time;
CREATE INDEX idx_sys_oper_log_oper_id_create_time
  ON sys_oper_log (oper_id, create_time DESC NULLS LAST, id DESC);
