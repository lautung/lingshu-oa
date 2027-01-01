-- 演示人事种子（#380，ADR 0071 §种子草案）：只在 demo profile 下执行。
--
-- 版本取 V144：demo-migration 与 db/migration 共用同一个 Flyway history（见 V141 头注释），
-- V143 已被人事底座（Java 迁移）占用，V144 是下一可用版本。不要复用 V140。
--
-- 内容：
--   1. 演示岗位与 in-service 档案：alice/bob/carol 各一条在职档案（对齐 V141 的演示部门、
--      各配单值主岗位；演示档案不绑定账号，见下方说明），另有一条无账号「待入职」档案
--      （入职日期在未来，派生第三态）。
--   2. 一条 30 天内到期的演示合同（挂在 alice 档案上），供员工页角标与合同页派生状态演示。
--   3. 演示审批模板「演示调岗审批」「演示离职审批」（未发布，单节点 DEPT_LEADER）与
--      oa_business_template 的 hr.transfer / hr.resign 映射；启动时由 DemoApprovalPublisher
--      走正常发布流程补产物、发布记录与引擎部署。
--   4. admin 划入演示部门：人事单据的发起人是人事操作员（admin），DEPT_LEADER 按
--      「发起人所在部门」解析，因此把 admin 放进演示部门后，alice 的调岗/离职单由
--      部门负责人 bob 审批（ADR 0069 的解析语义，审批人规则不按员工部门解析）。
--
-- 全部插入由 NOT EXISTS 守住，脚本重放不新增行；日期用 CURRENT_DATE ± INTERVAL（PostgreSQL
-- 与 H2 同形）；工号固定 EMP0001–EMP0004，服务端的递增生成从最大工号（含软删行）续号，
-- 不会与演示档案撞唯一索引。

-- ----------------------------
-- 演示岗位：档案的 post_id 是 NOT NULL 的单值主岗位，演示栈必须先有可选岗位。
-- ----------------------------
INSERT INTO sys_post (post_code, name, sort_value, status, create_time, update_time, is_deleted)
SELECT 'demo-specialist', '演示专员', 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM sys_post WHERE name = '演示专员' AND post_code = 'demo-specialist'
                  AND is_deleted = 0);

INSERT INTO sys_post (post_code, name, sort_value, status, create_time, update_time, is_deleted)
SELECT 'demo-manager', '演示主管', 2, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM sys_post WHERE name = '演示主管' AND post_code = 'demo-manager'
                  AND is_deleted = 0);

-- ----------------------------
-- admin 划入演示部门：DEPT_LEADER 解析的是「发起人所在部门」的负责人，人事单据的发起人
-- 是人事操作员 admin；不划入部门则提交时审批人解析失败。已有部门的行不动。
-- ----------------------------
UPDATE sys_user
SET dept_id = (SELECT d.id FROM sys_dept d
               WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0),
    update_time = CURRENT_TIMESTAMP
WHERE username = 'admin' AND is_deleted = 0 AND dept_id IS NULL
  AND EXISTS (SELECT 1 FROM sys_dept d
              WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0);

-- ----------------------------
-- 演示档案：alice/bob/carol 在职（各自单值主岗位），另有一条无账号待入职档案。
--
-- 三条演示档案故意不绑定账号（user_id 为 NULL）：绑定后 sys_user 的组织写面会按
-- ADR 0071 只读（「部门与岗位由人事档案维护」），而既有的部门负责人 e2e（p0-9 把
-- alice 划到临时部门、p0-11 的 ensureAliceInDemoDept 把她划回来）必须能改账号部门。
-- 组织归属写回账号的主路径由测试自己用「新账号 + 新档案」覆盖（见 web/tests 的
-- hr 套件与 e2e 主路径），演示种子只提供可读的在职/待入职档案与合同。
-- 已存在同工号档案时整行不写（唯一索引 employee_no 不撞）。
-- ----------------------------
INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, dept_id, post_id, leader_id,
                         hire_date, status, remark, create_time, update_time, is_deleted)
SELECT 'EMP0001', NULL, '艾丽丝', '13800000002', 2, d.id, p.id, NULL,
       CAST(CONCAT(EXTRACT(YEAR FROM CURRENT_DATE)::int, '-01-05') AS DATE), 1, '演示档案：在职员工（未绑定账号）',
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_dept d
JOIN sys_post p ON p.name = '演示专员' AND p.is_deleted = 0
WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM hr_employee e WHERE e.employee_no = 'EMP0001')
ORDER BY p.id LIMIT 1;

INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, dept_id, post_id, leader_id,
                         hire_date, status, remark, create_time, update_time, is_deleted)
SELECT 'EMP0002', NULL, '鲍勃', '13800000003', 1, d.id, p.id, NULL,
       CAST(CONCAT(EXTRACT(YEAR FROM CURRENT_DATE)::int, '-01-05') AS DATE), 1, '演示档案：演示部门负责人（未绑定账号）',
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_dept d
JOIN sys_post p ON p.name = '演示主管' AND p.is_deleted = 0
WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM hr_employee e WHERE e.employee_no = 'EMP0002')
ORDER BY p.id LIMIT 1;

INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, dept_id, post_id, leader_id,
                         hire_date, status, remark, create_time, update_time, is_deleted)
SELECT 'EMP0003', NULL, '卡萝', '13800000004', 2, d.id, p.id, NULL,
       CAST(CONCAT(EXTRACT(YEAR FROM CURRENT_DATE)::int, '-01-05') AS DATE), 1, '演示档案：在职员工（未绑定账号）',
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_dept d
JOIN sys_post p ON p.name = '演示专员' AND p.is_deleted = 0
WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM hr_employee e WHERE e.employee_no = 'EMP0003')
ORDER BY p.id LIMIT 1;

-- 待入职：无账号，入职日期在未来（status=1 但 hire_date > 今天 → 派生「待入职」）。
INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, dept_id, post_id, leader_id,
                         hire_date, status, remark, create_time, update_time, is_deleted)
SELECT 'EMP0004', NULL, '演示待入职', '13800009999', 0, d.id, p.id, NULL,
       CURRENT_DATE + INTERVAL '15' DAY, 1, '演示档案：待入职（无账号）',
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_dept d
JOIN sys_post p ON p.name = '演示专员' AND p.is_deleted = 0
WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM hr_employee e WHERE e.employee_no = 'EMP0004')
ORDER BY p.id LIMIT 1;

-- ----------------------------
-- 30 天内到期的演示合同：挂在 EMP0001（艾丽丝演示档案）上，供员工页「合同 30 天内到期」
-- 角标与合同页派生状态演示。
-- ----------------------------
INSERT INTO hr_employee_contract (employee_id, contract_type, start_date, end_date, signed_date,
                                  status, remark, create_time, update_time, is_deleted)
SELECT e.id, 1, CURRENT_DATE - INTERVAL '345' DAY, CURRENT_DATE + INTERVAL '20' DAY,
       CURRENT_DATE - INTERVAL '345' DAY, 1, '演示合同（30 天内到期）',
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM hr_employee e
WHERE e.employee_no = 'EMP0001' AND e.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM hr_employee_contract c
                  WHERE c.employee_id = e.id AND c.remark = '演示合同（30 天内到期）'
                    AND c.is_deleted = 0);

-- ----------------------------
-- 人事域业务模板：调岗/离职各一份，单节点「部门负责人审批」（ADR 0065/0069）。
-- 种成未发布，启动时由 DemoApprovalPublisher 走正常发布流程补产物、发布记录与引擎部署。
-- 模板名与 BPMN 里的 process id（hrTransfer / hrResign）成对，发布时随产物冻结成 sidecar。
-- ----------------------------
INSERT INTO oa_process_template (
  name, icon_url, process_type_id, form_props, form_options, description,
  process_definition_key, process_definition_path, status, create_time, update_time, is_deleted
)
SELECT
  '演示调岗审批', '', t.id,
  '[]',
  '{"submitBtn":true,"form":{"labelPosition":"top"}}',
  '人事调岗单的业务审批模板：部门负责人单节点审批。',
  'hrTransfer', 'processes/hr-transfer.zip', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_type t
WHERE t.name = '演示审批' AND t.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_process_template p
                  WHERE p.process_definition_key = 'hrTransfer' AND p.is_deleted = 0);

INSERT INTO oa_process_template (
  name, icon_url, process_type_id, form_props, form_options, description,
  process_definition_key, process_definition_path, status, create_time, update_time, is_deleted
)
SELECT
  '演示离职审批', '', t.id,
  '[]',
  '{"submitBtn":true,"form":{"labelPosition":"top"}}',
  '人事离职单的业务审批模板：部门负责人单节点审批。',
  'hrResign', 'processes/hr-resign.zip', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_type t
WHERE t.name = '演示审批' AND t.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_process_template p
                  WHERE p.process_definition_key = 'hrResign' AND p.is_deleted = 0);

-- 审批人规则：单节点 DEPT_LEADER（目标为空，按发起人所在部门解析）。
INSERT INTO oa_process_approver_rule (process_template_id, task_definition_key, source_type,
                                      target_id, create_time, update_time, is_deleted)
SELECT p.id, 'deptLeaderReview', 'DEPT_LEADER', NULL,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_template p
WHERE p.process_definition_key = 'hrTransfer' AND p.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_process_approver_rule r
                  WHERE r.process_template_id = p.id
                    AND r.task_definition_key = 'deptLeaderReview');

INSERT INTO oa_process_approver_rule (process_template_id, task_definition_key, source_type,
                                      target_id, create_time, update_time, is_deleted)
SELECT p.id, 'deptLeaderReview', 'DEPT_LEADER', NULL,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_template p
WHERE p.process_definition_key = 'hrResign' AND p.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_process_approver_rule r
                  WHERE r.process_template_id = p.id
                    AND r.task_definition_key = 'deptLeaderReview');

-- 业务键映射（ADR 0067）：hr.transfer / hr.resign → 各自模板。
INSERT INTO oa_business_template (business_type, process_template_id, create_time, update_time, is_deleted)
SELECT 'hr.transfer', p.id, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_template p
WHERE p.process_definition_key = 'hrTransfer' AND p.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_business_template b WHERE b.business_type = 'hr.transfer')
ORDER BY p.id LIMIT 1;

INSERT INTO oa_business_template (business_type, process_template_id, create_time, update_time, is_deleted)
SELECT 'hr.resign', p.id, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_template p
WHERE p.process_definition_key = 'hrResign' AND p.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_business_template b WHERE b.business_type = 'hr.resign')
ORDER BY p.id LIMIT 1;
