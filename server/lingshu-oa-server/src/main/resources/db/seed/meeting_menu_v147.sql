-- 日程会议底座菜单种子（#388，ADR 0080 §6）。
--
-- 由 V147 Java 迁移执行：复用（必要时新建）业务一级目录 /business、新增会议管理目录
-- /business/meeting、两页（会议室管理 /business/meeting/room、预约台账 /business/meeting/booking）
-- 与五个按钮点（meeting:room:add|edit|remove|status、meeting:booking:cancel），显式补授 super_admin。
-- 页面路径是绝对路径（V111 规则）；按钮行 path/component 为空，perms 必填且唯一。
-- 办事面两页（我的日程 /work/my-schedule、会议室预约 /work/meeting-booking）登录即有，不进后台菜单。
-- 所有插入都以 NOT EXISTS 守住，空库与既有库重复执行都不会多出行。
-- 目录祖先读取时也会由 BackofficeGrant 自动补齐（与 V117 的 /monitor、V139 的 /business/attendance 同一写法）。

-- ----------------------------
-- 目录：/business（业务，蓝图 §6 一级六项，ADR 0059 修订；V139/V143 可能已建）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT 0,'业务',0,'/business','Layout','','',3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m
                  WHERE m.path='/business' AND m.parent_id=0 AND m.type=0 AND m.is_deleted=0);

-- ----------------------------
-- 目录：/business/meeting（会议管理，挂业务下）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT b.id,'会议管理',0,'/business/meeting','Layout','','',5,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu b
WHERE b.path='/business' AND b.parent_id=0 AND b.type=0 AND b.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m
                  WHERE m.path='/business/meeting' AND m.type=0 AND m.is_deleted=0);

-- ----------------------------
-- 页面：/business/meeting/room（会议室管理，组件 business/meeting/room/index）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT d.id,'会议室管理',1,'/business/meeting/room','business/meeting/room/index','','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu d
WHERE d.path='/business/meeting' AND d.type=0 AND d.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu p
                  WHERE p.path='/business/meeting/room' AND p.type=1 AND p.is_deleted=0);

-- ----------------------------
-- 页面：/business/meeting/booking（预约台账，组件 business/meeting/booking/index）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT d.id,'预约台账',1,'/business/meeting/booking','business/meeting/booking/index','','',2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu d
WHERE d.path='/business/meeting' AND d.type=0 AND d.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu p
                  WHERE p.path='/business/meeting/booking' AND p.type=1 AND p.is_deleted=0);

-- ----------------------------
-- 按钮点：会议室管理页四个（新增/修改/删除/启停）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'新增会议室',2,'','','meeting:room:add','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/meeting/room' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='meeting:room:add' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'修改会议室',2,'','','meeting:room:edit','',2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/meeting/room' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='meeting:room:edit' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'删除会议室',2,'','','meeting:room:remove','',3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/meeting/room' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='meeting:room:remove' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'启用停用会议室',2,'','','meeting:room:status','',4,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/meeting/room' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='meeting:room:status' AND b.is_deleted=0);

-- ----------------------------
-- 按钮点：预约台账页一个（强制取消未开始的已生效预约）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'强制取消预约',2,'','','meeting:booking:cancel','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/meeting/booking' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='meeting:booking:cancel' AND b.is_deleted=0);

-- ----------------------------
-- 显式补授 super_admin：授本次新增的两级目录/页面/按钮，不重授全量。
-- ----------------------------
INSERT INTO sys_role_menu (role_id,menu_id,create_time,update_time,is_deleted)
SELECT r.id,m.id,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_role r
JOIN sys_menu m ON m.is_deleted=0 AND (
       (m.type=0 AND m.path IN ('/business','/business/meeting'))
    OR (m.type=1 AND m.path IN ('/business/meeting/room','/business/meeting/booking'))
    OR (m.type=2 AND m.perms IN ('meeting:room:add','meeting:room:edit','meeting:room:remove',
                                 'meeting:room:status','meeting:booking:cancel'))
)
LEFT JOIN sys_role_menu existing
       ON existing.role_id=r.id
      AND existing.menu_id=m.id
      AND existing.is_deleted=0
WHERE r.role_code='super_admin'
  AND r.is_deleted=0
  AND existing.id IS NULL;
