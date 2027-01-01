-- 演示日程会议种子（#392，ADR 0080 §种子草案）：只在 demo profile 下执行。
--
-- 版本取 V148：demo-migration 与 db/migration 共用同一个 Flyway history（见 V141 头注释），
-- V147 已被日程会议底座（Java 迁移）占用，V148 是下一可用版本。
--
-- 内容：
--   1. 两间演示会议室：「301 小会议室」免审（need_approval = 0）、「302 大会议室」需部门负责人
--      审批（need_approval = 1），都配 09:00–18:00 开放时段。
--   2. 「演示会议室预约审批」未发布模板（单节点 DEPT_LEADER）+ 审批人规则 + oa_business_template
--      的 schedule.room_booking 映射；启动时由 DemoApprovalPublisher.ensureSchedulePublished
--      走正常发布流程补产物、发布记录与引擎部署。
--   3. admin 划入演示部门（DEPT_LEADER 按发起人所在部门解析；与 V141/V144/V146 同一前提）。
--
-- 日程事件与预约本身交给 DemoScheduleSeeder 在每次启动时按 CURRENT_DATE 落：
-- Flyway 迁移只跑一次，写死的「今天」过一天就过期，而工作台今日日程必须天天有内容。
--
-- 全部插入由 NOT EXISTS 守住，脚本重放不新增行。

-- ----------------------------
-- admin 划入演示部门：会议室的审批人按发起人所在部门解析。
-- ----------------------------
UPDATE sys_user
SET dept_id = (SELECT d.id FROM sys_dept d
               WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0),
    update_time = CURRENT_TIMESTAMP
WHERE username = 'admin' AND is_deleted = 0 AND dept_id IS NULL
  AND EXISTS (SELECT 1 FROM sys_dept d
              WHERE d.name = '演示部门' AND d.parent_id = 0 AND d.is_deleted = 0);

-- ----------------------------
-- 演示会议室：一间免审、一间需审批；开放时段 09:00–18:00 让「超出开放时段」校验可演示。
-- ----------------------------
INSERT INTO meeting_room (name, location, capacity, equipment, open_start, open_end, need_approval,
                          status, sort_order, remark, create_time, update_time, is_deleted)
SELECT '301 小会议室', '3 层东侧', 6, '白板、电视', '09:00:00', '18:00:00', 0, 1, 1,
       '演示会议室：免审，提交即生效', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM meeting_room WHERE name = '301 小会议室' AND is_deleted = 0);

INSERT INTO meeting_room (name, location, capacity, equipment, open_start, open_end, need_approval,
                          status, sort_order, remark, create_time, update_time, is_deleted)
SELECT '302 大会议室', '3 层西侧', 20, '投影、视频会议', '09:00:00', '18:00:00', 1, 1, 2,
       '演示会议室：需部门负责人审批，审批中即占住时段', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
WHERE NOT EXISTS (SELECT 1 FROM meeting_room WHERE name = '302 大会议室' AND is_deleted = 0);

-- ----------------------------
-- 演示会议室预约审批模板（未发布）：单节点 deptLeaderReview，模板名与 BPMN process id 成对。
-- ----------------------------
INSERT INTO oa_process_template (
  name, icon_url, process_type_id, form_props, form_options, description,
  process_definition_key, process_definition_path, status, create_time, update_time, is_deleted
)
SELECT
  '演示会议室预约审批', '', t.id,
  '[]',
  '{"submitBtn":true,"form":{"labelPosition":"top"}}',
  '会议室预约的业务审批模板：部门负责人单节点审批。',
  'scheduleBooking', 'processes/schedule-room-booking.zip', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_type t
WHERE t.name = '演示审批' AND t.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_process_template p
                  WHERE p.process_definition_key = 'scheduleBooking' AND p.is_deleted = 0);

-- 审批人规则：单节点 DEPT_LEADER（目标为空，按发起人所在部门解析）。
INSERT INTO oa_process_approver_rule (process_template_id, task_definition_key, source_type,
                                      target_id, create_time, update_time, is_deleted)
SELECT p.id, 'deptLeaderReview', 'DEPT_LEADER', NULL,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_template p
WHERE p.process_definition_key = 'scheduleBooking' AND p.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_process_approver_rule r
                  WHERE r.process_template_id = p.id
                    AND r.task_definition_key = 'deptLeaderReview');

-- 业务键映射（ADR 0067）：schedule.room_booking → 演示会议室预约模板。
INSERT INTO oa_business_template (business_type, process_template_id, create_time, update_time, is_deleted)
SELECT 'schedule.room_booking', p.id, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM oa_process_template p
WHERE p.process_definition_key = 'scheduleBooking' AND p.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM oa_business_template b
                  WHERE b.business_type = 'schedule.room_booking')
ORDER BY p.id LIMIT 1;
