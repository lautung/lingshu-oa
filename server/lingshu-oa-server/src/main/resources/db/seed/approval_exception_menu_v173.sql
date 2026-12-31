-- 审批异常清单页面与异常改派按钮点种子（#602，P4b）。
-- 由 V173 Java 迁移执行：在 /system/processMgr 目录下新增独立页面 /system/processMgr/exception，
-- 并在该页面下新增独立按钮点 process:exception:reassign；两者显式补授 super_admin。
-- 所有插入以 NOT EXISTS 守住，空库与既有库重复执行都不会多出行。

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'审批异常清单',1,'/system/processMgr/exception','system/processMgr/exception/index','','',2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM (SELECT id FROM sys_menu WHERE path='processMgr' AND type=0 AND is_deleted=0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.path='/system/processMgr/exception' AND m.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'异常改派',2,'','','process:exception:reassign','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM (SELECT id FROM sys_menu WHERE path='/system/processMgr/exception' AND type=1 AND is_deleted=0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu b WHERE b.perms='process:exception:reassign' AND b.is_deleted=0);

INSERT INTO sys_role_menu (role_id,menu_id,create_time,update_time,is_deleted)
SELECT r.id,m.id,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_role r
JOIN sys_menu m ON m.is_deleted=0
  AND (m.path='/system/processMgr/exception' OR m.perms='process:exception:reassign')
LEFT JOIN sys_role_menu existing
       ON existing.role_id=r.id
      AND existing.menu_id=m.id
      AND existing.is_deleted=0
WHERE r.role_code='super_admin'
  AND r.is_deleted=0
  AND existing.id IS NULL;
