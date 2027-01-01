-- 用户-角色关系行唯一约束（#639 review）：交叉并发 doAssign / assignUsers 与删角色
-- 会同时改写 sys_user_role；锁序之外再加数据库唯一兜底，禁止同一用户-角色出现重复活跃关系行。
--
-- 先安全去重：同一 (user_id, role_id) 只保留一条，优先保留未逻辑删除行，同状态保留最小 id。
DELETE FROM sys_user_role duplicate
USING sys_user_role keeper
WHERE duplicate.user_id = keeper.user_id
  AND duplicate.role_id = keeper.role_id
  AND (keeper.is_deleted < duplicate.is_deleted
       OR (keeper.is_deleted = duplicate.is_deleted AND keeper.id < duplicate.id));

-- 关系行清理路径改为物理删除（SysUserRoleRepository.deleteByUserId/deleteByRoleId），
-- 避免逻辑删除残留行占用唯一键导致重新授予同一角色时冲突。
ALTER TABLE sys_user_role
  ADD CONSTRAINT uk_sys_user_role_user_role UNIQUE (user_id, role_id);
