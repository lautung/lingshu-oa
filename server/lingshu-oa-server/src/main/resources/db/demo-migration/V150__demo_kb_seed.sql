-- 演示知识库种子（#395，ADR 0081 §种子草案）：只在 demo profile 下执行。
--
-- 版本取 V150：demo-migration 与 db/migration 共用同一个 Flyway history（见 V141 头注释），
-- V149 已被文档知识库底座（Java 迁移）占用，V150 是下一可用版本。
--
-- 内容：
--   1. 「团队公共空间」（ALL_READ，admin 为 ADMIN）：含「入职指南」「制度规范」两个目录，
--      以及各自目录下已发布的纯文本/安全 HTML 演示文档（「新员工入职必读」「研发协作与值班规范」）。
--   2. 「研发项目空间」（RESTRICTED，admin 为 ADMIN，演示部门为 DEPT READ 协作者）：
--      含已发布文档「项目里程碑与接口约定」（带单篇分享给 alice 的 EDIT 权限）与草稿「项目周报草稿」
--      （由 admin 创建、status=0，供演示草稿按成员隔离）。
--
-- 全部插入由 NOT EXISTS 守住，脚本重放不新增行。

-- ----------------------------
-- 1. 公共知识空间：团队公共空间（ALL_READ）
-- ----------------------------
INSERT INTO kb_space (name, description, visibility, owner_id, status, sort_no,
                      create_time, update_time, is_deleted)
SELECT '团队公共空间', '全员可浏览的团队知识沉淀空间（含入职指南与制度规范）',
       'ALL_READ', u.id, 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_user u
WHERE u.username = 'admin' AND u.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_space s
                  WHERE s.name = '团队公共空间' AND s.is_deleted = 0);

INSERT INTO kb_space_member (space_id, target_type, target_id, role, create_time, update_time)
SELECT s.id, 'USER', u.id, 'ADMIN', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM kb_space s
JOIN sys_user u ON u.username = 'admin' AND u.is_deleted = 0
WHERE s.name = '团队公共空间' AND s.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_space_member m
                  WHERE m.space_id = s.id AND m.target_type = 'USER' AND m.target_id = u.id);

-- 目录：入职指南、制度规范
INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, content, status, sort_no,
                    created_by, updated_by, publish_time, create_time, update_time, is_deleted)
SELECT s.id, 0, ',0,', 'FOLDER', '入职指南', NULL, 1, 1,
       u.id, u.id, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM kb_space s
JOIN sys_user u ON u.username = 'admin' AND u.is_deleted = 0
WHERE s.name = '团队公共空间' AND s.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_doc d
                  WHERE d.space_id = s.id AND d.parent_id = 0
                    AND d.node_type = 'FOLDER' AND d.title = '入职指南' AND d.is_deleted = 0);

INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, content, status, sort_no,
                    created_by, updated_by, publish_time, create_time, update_time, is_deleted)
SELECT s.id, 0, ',0,', 'FOLDER', '制度规范', NULL, 1, 2,
       u.id, u.id, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM kb_space s
JOIN sys_user u ON u.username = 'admin' AND u.is_deleted = 0
WHERE s.name = '团队公共空间' AND s.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_doc d
                  WHERE d.space_id = s.id AND d.parent_id = 0
                    AND d.node_type = 'FOLDER' AND d.title = '制度规范' AND d.is_deleted = 0);

-- 已发布演示文档：新员工入职必读（安全 HTML）、研发协作与值班规范（纯文本段落）
INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, content, status, sort_no,
                    created_by, updated_by, publish_time, create_time, update_time, is_deleted)
SELECT s.id, f.id, CONCAT(',0,', f.id, ','), 'DOC', '新员工入职必读',
       '<h2>欢迎加入灵枢团队</h2><p>请按以下步骤完成入职准备：</p><ol><li>确认办公账号与考勤组归属。</li><li>阅读<strong>制度规范</strong>目录下的值班与协作约定。</li></ol>',
       1, 1, u.id, u.id, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM kb_space s
JOIN kb_doc f ON f.space_id = s.id AND f.node_type = 'FOLDER' AND f.title = '入职指南' AND f.is_deleted = 0
JOIN sys_user u ON u.username = 'admin' AND u.is_deleted = 0
WHERE s.name = '团队公共空间' AND s.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_doc d
                  WHERE d.space_id = s.id AND d.parent_id = f.id
                    AND d.node_type = 'DOC' AND d.title = '新员工入职必读' AND d.is_deleted = 0);

INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, content, status, sort_no,
                    created_by, updated_by, publish_time, create_time, update_time, is_deleted)
SELECT s.id, f.id, CONCAT(',0,', f.id, ','), 'DOC', '研发协作与值班规范',
       '<p>日常需求与变更请在工作台发起对应审批单，紧急线上事项同步值班负责人并在知识库沉淀复盘纪要。</p>',
       1, 1, u.id, u.id, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM kb_space s
JOIN kb_doc f ON f.space_id = s.id AND f.node_type = 'FOLDER' AND f.title = '制度规范' AND f.is_deleted = 0
JOIN sys_user u ON u.username = 'admin' AND u.is_deleted = 0
WHERE s.name = '团队公共空间' AND s.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_doc d
                  WHERE d.space_id = s.id AND d.parent_id = f.id
                    AND d.node_type = 'DOC' AND d.title = '研发协作与值班规范' AND d.is_deleted = 0);

-- ----------------------------
-- 2. 受限知识空间：研发项目空间（RESTRICTED）
-- ----------------------------
INSERT INTO kb_space (name, description, visibility, owner_id, status, sort_no,
                      create_time, update_time, is_deleted)
SELECT '研发项目空间', '仅指定部门与协作者可访问的项目文档空间（含草稿隔离与单篇扩权样例）',
       'RESTRICTED', u.id, 1, 2, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM sys_user u
WHERE u.username = 'admin' AND u.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_space s
                  WHERE s.name = '研发项目空间' AND s.is_deleted = 0);

INSERT INTO kb_space_member (space_id, target_type, target_id, role, create_time, update_time)
SELECT s.id, 'USER', u.id, 'ADMIN', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM kb_space s
JOIN sys_user u ON u.username = 'admin' AND u.is_deleted = 0
WHERE s.name = '研发项目空间' AND s.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_space_member m
                  WHERE m.space_id = s.id AND m.target_type = 'USER' AND m.target_id = u.id);

-- 部门协作者：演示部门授予 READ（部门成员默认只读空间内已发布文档）
INSERT INTO kb_space_member (space_id, target_type, target_id, role, create_time, update_time)
SELECT s.id, 'DEPT', dept.id, 'READ', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM kb_space s
JOIN sys_dept dept ON dept.name = '演示部门' AND dept.parent_id = 0 AND dept.is_deleted = 0
WHERE s.name = '研发项目空间' AND s.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_space_member m
                  WHERE m.space_id = s.id AND m.target_type = 'DEPT' AND m.target_id = dept.id);

-- 已发布文档：项目里程碑与接口约定
INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, content, status, sort_no,
                    created_by, updated_by, publish_time, create_time, update_time, is_deleted)
SELECT s.id, 0, ',0,', 'DOC', '项目里程碑与接口约定',
       '<p>本篇用于记录当前迭代里程碑、联调时间窗与接口契约变更说明。</p>',
       1, 1, u.id, u.id, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM kb_space s
JOIN sys_user u ON u.username = 'admin' AND u.is_deleted = 0
WHERE s.name = '研发项目空间' AND s.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_doc d
                  WHERE d.space_id = s.id AND d.parent_id = 0
                    AND d.node_type = 'DOC' AND d.title = '项目里程碑与接口约定' AND d.is_deleted = 0);

-- 草稿样例：项目周报草稿（admin 创建，status=0；alice 仅空间 READ 时不可见）
INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, content, status, sort_no,
                    created_by, updated_by, publish_time, create_time, update_time, is_deleted)
SELECT s.id, 0, ',0,', 'DOC', '项目周报草稿',
       '<p>本周待整理事项（草稿态仅创建人、空间管理员与单篇协作者可见）。</p>',
       0, 2, u.id, u.id, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0
FROM kb_space s
JOIN sys_user u ON u.username = 'admin' AND u.is_deleted = 0
WHERE s.name = '研发项目空间' AND s.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_doc d
                  WHERE d.space_id = s.id AND d.parent_id = 0
                    AND d.node_type = 'DOC' AND d.title = '项目周报草稿' AND d.is_deleted = 0);

-- 单篇扩权分享样例：将「项目里程碑与接口约定」单独授 EDIT 给 alice（空间角色为 READ，单篇扩权为 EDIT）
INSERT INTO kb_doc_member (doc_id, target_type, target_id, role, create_time, update_time)
SELECT d.id, 'USER', u.id, 'EDIT', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM kb_doc d
JOIN kb_space s ON s.id = d.space_id AND s.name = '研发项目空间' AND s.is_deleted = 0
JOIN sys_user u ON u.username = 'alice' AND u.is_deleted = 0
WHERE d.title = '项目里程碑与接口约定' AND d.is_deleted = 0
  AND NOT EXISTS (SELECT 1 FROM kb_doc_member dm
                  WHERE dm.doc_id = d.id AND dm.target_type = 'USER' AND dm.target_id = u.id);
