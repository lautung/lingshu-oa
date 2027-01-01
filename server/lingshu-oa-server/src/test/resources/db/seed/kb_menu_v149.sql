-- 文档知识库底座菜单种子（#391，ADR 0081）。
--
-- 由 V149 Java 迁移执行：复用（必要时新建）业务一级目录 /business、新增知识库管理目录
-- /business/kb、页面（知识空间管理 /business/kb/spaces）与四个按钮点
-- （kb:space:add|edit|archive|remove），显式补授 super_admin。
-- 页面路径是绝对路径（V111 规则）；按钮行 path/component 为空，perms 必填且唯一。
-- 办事面入口（/work/kb）登录即有，不进后台菜单。
-- 所有插入都以 NOT EXISTS 守住，空库与既有库重复执行都不会多出行。

-- ----------------------------
-- 目录：/business（业务，蓝图 §6 一级六项，ADR 0059 修订）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT 0,'业务',0,'/business','Layout','','',3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m
                  WHERE m.path='/business' AND m.parent_id=0 AND m.type=0 AND m.is_deleted=0);

-- ----------------------------
-- 目录：/business/kb（知识库管理，挂业务下）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT b.id,'知识库管理',0,'/business/kb','Layout','','',6,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu b
WHERE b.path='/business' AND b.parent_id=0 AND b.type=0 AND b.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m
                  WHERE m.path='/business/kb' AND m.type=0 AND m.is_deleted=0);

-- ----------------------------
-- 页面：/business/kb/spaces（知识空间管理，组件 business/kb/spaces/index）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT d.id,'知识空间管理',1,'/business/kb/spaces','business/kb/spaces/index','','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu d
WHERE d.path='/business/kb' AND d.type=0 AND d.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu p
                  WHERE p.path='/business/kb/spaces' AND p.type=1 AND p.is_deleted=0);

-- ----------------------------
-- 按钮点：知识空间管理页四个（新增/修改/归档恢复/删除）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'新增知识空间',2,'','','kb:space:add','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/kb/spaces' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='kb:space:add' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'修改知识空间',2,'','','kb:space:edit','',2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/kb/spaces' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='kb:space:edit' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'归档恢复知识空间',2,'','','kb:space:archive','',3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/kb/spaces' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='kb:space:archive' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'删除知识空间',2,'','','kb:space:remove','',4,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/kb/spaces' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='kb:space:remove' AND b.is_deleted=0);

-- #640 T11 / #651：手动重建检索索引按钮（对应生产 V6 迁移的同名按钮）。
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'重建检索索引',2,'','','kb:reindex','',5,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/kb/spaces' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='kb:reindex' AND b.is_deleted=0);

-- ----------------------------
-- 显式补授 super_admin：授本次新增的两级目录/页面/按钮，不重授全量。
-- ----------------------------
INSERT INTO sys_role_menu (role_id,menu_id,create_time,update_time,is_deleted)
SELECT r.id,m.id,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_role r
JOIN sys_menu m ON m.is_deleted=0 AND (
       (m.type=0 AND m.path IN ('/business','/business/kb'))
    OR (m.type=1 AND m.path IN ('/business/kb/spaces'))
    OR (m.type=2 AND m.perms IN ('kb:space:add','kb:space:edit','kb:space:archive','kb:space:remove','kb:reindex'))
)
LEFT JOIN sys_role_menu existing
       ON existing.role_id=r.id
      AND existing.menu_id=m.id
      AND existing.is_deleted=0
WHERE r.role_code='super_admin'
  AND r.is_deleted=0
  AND existing.id IS NULL;
