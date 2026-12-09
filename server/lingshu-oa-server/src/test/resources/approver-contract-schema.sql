-- 审批人规则与解析合同夹具（ADR 0065/0069，#285）：部门/岗位/角色作为审批人来源。
-- 只动本票夹具行（8xx 高位 id），不碰其他合同类的种子——整表 DELETE 会把 auth-contract-schema
-- 种的演示部门 100 连同别人的部门树一起删掉（#403）。
--
-- 两处职责：本脚本负责「每个方法前可重放地种」，组织行的跨类回收在
-- ContractFixtures.clearApproverOrganizationFixtures——引用本脚本的类必须在自己
-- @AfterEach 里调用它，否则残留的角色绑定会让 DataScopeResolver 给种子账号凭空补
-- 「本人行」，后续断言数据范围的类随执行顺序转红。增删夹具行时两处 id 列表同步改。

DELETE FROM sys_dept WHERE id IN (801, 802, 803, 804);
INSERT INTO sys_dept (id, parent_id, ancestors, name, leader_user_id, sort_value, status, is_deleted) VALUES
  (801, 0, ',0,801,', '研发部', 3, 1, 1, 0),
  (802, 0, ',0,802,', '无主部门', NULL, 2, 1, 0),
  (803, 0, ',0,803,', '停用部门', 3, 3, 0, 0),
  (804, 0, ',0,804,', '自审部门', 2, 4, 1, 0);

UPDATE sys_user SET dept_id = NULL WHERE id IN (2, 3, 4, 5);
UPDATE sys_user SET dept_id = 804 WHERE id = 2;
UPDATE sys_user SET dept_id = 801 WHERE id IN (3, 4);
UPDATE sys_user SET dept_id = 802 WHERE id = 5;

DELETE FROM sys_post WHERE id IN (811, 812);
INSERT INTO sys_post (id, post_code, name, sort_value, status, is_deleted) VALUES
  (811, 'manager', '经理岗', 1, 1, 0),
  (812, 'idle', '停用岗', 2, 0, 0);
-- 按夹具岗位 id 删，不按 user_id：口径与 ContractFixtures 的回收一致，别误伤同号账号上他人的绑定。
DELETE FROM sys_user_post WHERE post_id IN (811, 812);
INSERT INTO sys_user_post (user_id, post_id, is_deleted) VALUES (3, 811, 0), (4, 811, 0);

DELETE FROM sys_role WHERE id IN (821, 822, 823, 825);
INSERT INTO sys_role (id, role_name, role_code, is_deleted) VALUES
  (821, '审批角色', 'approver_pair', 0),
  (822, '已删角色', 'approver_deleted', 1),
  (823, '三人组', 'approver_trio', 0),
  (825, '仅申请人', 'approver_self_only', 0);
DELETE FROM sys_user_role WHERE role_id IN (821, 822, 823, 825);
INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES
  (821, 3, 0), (821, 4, 0),
  (823, 3, 0), (823, 4, 0), (823, 5, 0),
  (825, 2, 0);

DELETE FROM oa_process_approver_rule;
