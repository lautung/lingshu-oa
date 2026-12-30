-- 审批模板「模拟运行」按钮点种子（#581，ADR 0095）。
--
-- 由 V162 Java 迁移执行：在 /system/processSet/processTemplate 页面下新增 type=2 按钮，
-- perms=process:template:simulate，并显式补授 super_admin。设计（add/edit）、模拟与发布
-- 分别授权：模拟端点只认本按钮点，不凭页面读权限或登录放行。所有插入都以 NOT EXISTS
-- 守住，空库与既有库重复执行都不会多出行。

-- ----------------------------
-- 按钮：模拟运行（挂在审批模板页面下）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'模拟运行',2,'','','process:template:simulate','',6,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM (SELECT id FROM sys_menu WHERE path='/system/processSet/processTemplate' AND type=1 AND is_deleted=0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu b WHERE b.perms='process:template:simulate' AND b.is_deleted=0);

-- ----------------------------
-- 显式补授 super_admin：只授本次新增的按钮，不重授全量。
-- ----------------------------
INSERT INTO sys_role_menu (role_id,menu_id,create_time,update_time,is_deleted)
SELECT r.id,m.id,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_role r
JOIN sys_menu m ON m.is_deleted=0 AND m.type=2 AND m.perms='process:template:simulate'
LEFT JOIN sys_role_menu existing
       ON existing.role_id=r.id
      AND existing.menu_id=m.id
      AND existing.is_deleted=0
WHERE r.role_code='super_admin'
  AND r.is_deleted=0
  AND existing.id IS NULL;
