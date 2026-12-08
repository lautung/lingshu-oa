-- 演示报销种子（#387，ADR 0072 §种子草案）：只在 demo profile 下执行。
--
-- 版本取 V146：demo-migration 与 db/migration 共用同一个 Flyway history（见 V141 头注释），
-- V145 已被报销底座（Java 迁移）占用，V146 是下一可用版本。
--
-- 内容：
--   1. 「演示报销审批」未发布模板（单节点 DEPT_LEADER）+ 审批人规则 + oa_business_template
--      的 expense.claim 映射；启动时由 DemoApprovalPublisher.ensureExpensePublished 走正常
--      发布流程补产物、发布记录与引擎部署。
--   2. admin 划入演示部门（DEPT_LEADER 按发起人所在部门解析；与 V144 同一前提，已存在的行不动）。
--   3. 演示报销单：alice 一张已通过待付款、一张审批中，bob 一张已付款（供台账/统计/付款演示）；
--      明细与一张发票，日期用 CURRENT_DATE ± INTERVAL（MySQL 与 H2 同形）。
--
-- 全部插入由 NOT EXISTS 守住，脚本重放不新增行；单号取 id 自增，不写死。

-- ----------------------------
-- admin 划入演示部门：报销单可由 admin 提交（演示主路径用 alice，但 admin 也应有部门）。
-- ----------------------------
UPDATE sys_user
SET dept_id = (SELECT d.id FROM sys_dept d
               WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0),
    update_time = CURRENT_TIMESTAMP
WHERE username = 'admin' AND is_deleted = 0 AND dept_id IS NULL
  AND EXISTS (SELECT 1 FROM sys_dept d
              WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0);

-- ----------------------------
-- 演示报销审批模板（未发布）：单节点 deptLeaderReview，模板名与 BPMN process id 成对。
-- ----------------------------
INSERT INTO oa_process_template (
  name, icon_url, process_type_id, form_props, form_options, description,
  process_definition_key, process_definition_path, status, create_time, update_time, is_deleted
)
SELECT
  '演示报销审批', '', t.id,
  '[]',
  '{"submitBtn":true,"form":{"labelPosition":"top"}}',
  '报销单的业务审批模板：部门负责人单节点审批。',
  'expenseClaim', 'processes/expense-claim.zip', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_type t
WHERE t.name = '演示审批' AND t.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_process_template p
                  WHERE p.process_definition_key = 'expenseClaim' AND p.is_deleted = 0);

-- 审批人规则：单节点 DEPT_LEADER（目标为空，按发起人所在部门解析）。
INSERT INTO oa_process_approver_rule (process_template_id, task_definition_key, source_type,
                                      target_id, create_time, update_time, is_deleted)
SELECT p.id, 'deptLeaderReview', 'DEPT_LEADER', NULL,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_template p
WHERE p.process_definition_key = 'expenseClaim' AND p.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_process_approver_rule r
                  WHERE r.process_template_id = p.id
                    AND r.task_definition_key = 'deptLeaderReview');

-- 业务键映射（ADR 0067）：expense.claim → 演示报销模板。
INSERT INTO oa_business_template (business_type, process_template_id, create_time, update_time, is_deleted)
SELECT 'expense.claim', p.id, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_template p
WHERE p.process_definition_key = 'expenseClaim' AND p.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_business_template b WHERE b.business_type = 'expense.claim')
ORDER BY p.id LIMIT 1;

-- ----------------------------
-- 演示报销单（挂演示部门，明细与发票各一条）。
--   alice：一张已通过待付款（供付款登记演示）、一张审批中；
--   bob：一张已付款（供付款状态与统计演示）。
-- 以「申请人 + 事由」判重，重放不新增；金额与明细之和一致（正常由服务端重算）。
-- ----------------------------
INSERT INTO expense_claim (applicant_id, dept_id, reason, total_amount, status, submit_time,
                           finish_time, pay_status, paid_time, paid_by, create_time, update_time, is_deleted)
SELECT u.id, d.id, '演示：差旅费报销（已通过待付款）', 420.00, 2,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, NULL, NULL,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_user u
JOIN sys_dept d ON d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0
WHERE u.username = 'alice' AND u.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM expense_claim c
                  WHERE c.applicant_id = u.id AND c.reason = '演示：差旅费报销（已通过待付款）'
                    AND c.is_deleted = 0);

INSERT INTO expense_claim (applicant_id, dept_id, reason, total_amount, status, submit_time,
                           finish_time, pay_status, paid_time, paid_by, create_time, update_time, is_deleted)
SELECT u.id, d.id, '演示：办公用品报销（审批中）', 88.00, 1,
       CURRENT_TIMESTAMP, NULL, 0, NULL, NULL,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_user u
JOIN sys_dept d ON d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0
WHERE u.username = 'alice' AND u.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM expense_claim c
                  WHERE c.applicant_id = u.id AND c.reason = '演示：办公用品报销（审批中）'
                    AND c.is_deleted = 0);

INSERT INTO expense_claim (applicant_id, dept_id, reason, total_amount, status, submit_time,
                           finish_time, pay_status, paid_time, paid_by, create_time, update_time, is_deleted)
SELECT u.id, d.id, '演示：通讯费报销（已付款）', 120.00, 2,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 1, CURRENT_TIMESTAMP, u.id,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_user u
JOIN sys_dept d ON d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0
WHERE u.username = 'bob' AND u.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM expense_claim c
                  WHERE c.applicant_id = u.id AND c.reason = '演示：通讯费报销（已付款）'
                    AND c.is_deleted = 0);

-- 草稿（status = 0）：只在本人「我的报销单」出现，后台台账/统计/附件下载永不外露。
-- 用 alice 的草稿演示「编辑 / 删除 / 提交」与「草稿不进台账」两侧语义（#387）。
INSERT INTO expense_claim (applicant_id, dept_id, reason, total_amount, status, submit_time,
                           finish_time, pay_status, paid_time, paid_by, create_time, update_time, is_deleted)
SELECT u.id, d.id, '演示：草稿报销（未提交）', 45.00, 0,
       NULL, NULL, 0, NULL, NULL,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_user u
JOIN sys_dept d ON d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0
WHERE u.username = 'alice' AND u.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM expense_claim c
                  WHERE c.applicant_id = u.id AND c.reason = '演示：草稿报销（未提交）'
                    AND c.is_deleted = 0);

-- 明细：每张演示单一条（交通/办公/通讯），发生日期取「昨天」。
-- 不能用 CONCAT(YEAR, '-', MONTH, '-05') 拼接：月份不补零会让 1–9 月在 H2 转 DATE 失败，
-- 且每月 1–4 日会产出未来日期（违反「发生日期不晚于今天」）。CURRENT_DATE ± INTERVAL
-- 与 V144 同形，MySQL 与 H2 都接受。
INSERT INTO expense_claim_item (claim_id, expense_date, expense_type, amount, description, sort_no,
                                create_time, update_time, is_deleted)
SELECT c.id, CURRENT_DATE - INTERVAL '1' DAY,
       '1', c.total_amount, '演示明细', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM expense_claim c
JOIN sys_user u ON u.id = c.applicant_id
WHERE c.reason = '演示：差旅费报销（已通过待付款）' AND c.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM expense_claim_item i
                  WHERE i.claim_id = c.id AND i.is_deleted = 0);

INSERT INTO expense_claim_item (claim_id, expense_date, expense_type, amount, description, sort_no,
                                create_time, update_time, is_deleted)
SELECT c.id, CURRENT_DATE - INTERVAL '1' DAY,
       '4', c.total_amount, '演示明细', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM expense_claim c
JOIN sys_user u ON u.id = c.applicant_id
WHERE c.reason = '演示：办公用品报销（审批中）' AND c.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM expense_claim_item i
                  WHERE i.claim_id = c.id AND i.is_deleted = 0);

INSERT INTO expense_claim_item (claim_id, expense_date, expense_type, amount, description, sort_no,
                                create_time, update_time, is_deleted)
SELECT c.id, CURRENT_DATE - INTERVAL '1' DAY,
       '5', c.total_amount, '演示明细', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM expense_claim c
JOIN sys_user u ON u.id = c.applicant_id
WHERE c.reason = '演示：通讯费报销（已付款）' AND c.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM expense_claim_item i
                  WHERE i.claim_id = c.id AND i.is_deleted = 0);

-- 草稿单的明细：没有明细的草稿在编辑页会被「至少需要一条费用明细」挡下，演示不完整。
INSERT INTO expense_claim_item (claim_id, expense_date, expense_type, amount, description, sort_no,
                                create_time, update_time, is_deleted)
SELECT c.id, CURRENT_DATE - INTERVAL '1' DAY,
       '4', c.total_amount, '演示草稿明细', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM expense_claim c
JOIN sys_user u ON u.id = c.applicant_id
WHERE c.reason = '演示：草稿报销（未提交）' AND c.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM expense_claim_item i
                  WHERE i.claim_id = c.id AND i.is_deleted = 0);

-- 发票：已通过待付款那张带一张发票号（无需文件也能演示）。
INSERT INTO expense_invoice (claim_id, invoice_no, invoice_code, amount, invoice_date, remark,
                             sort_no, create_time, update_time, is_deleted)
SELECT c.id, 'DEMO-INV-001', 'DEMO', c.total_amount,
       CURRENT_DATE - INTERVAL '1' DAY,
       '演示发票', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM expense_claim c
WHERE c.reason = '演示：差旅费报销（已通过待付款）' AND c.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM expense_invoice iv
                  WHERE iv.claim_id = c.id AND iv.invoice_no = 'DEMO-INV-001' AND iv.is_deleted = 0);
