-- 人事底座菜单与离职原因字典种子（#376，ADR 0071）。
--
-- 由 V143 Java 迁移执行：复用（必要时新建）业务一级目录 /business、新增人事管理目录 /business/hr、
-- 三页（员工档案/异动记录/劳动合同）与九个按钮点（hr:employee:add|edit|remove|transfer|resign|rehire、
-- hr:contract:add|renew|terminate），显式补授 super_admin，并种入离职原因字典 hr_resign_reason 四项。
-- 页面路径是绝对路径（V111 规则）；按钮行 path/component 为空，perms 必填且唯一。
-- 异动页只读，按 ADR 0071 不设按钮点。
-- 所有插入都以 NOT EXISTS 守住，空库与既有库重复执行都不会多出行。
-- 目录祖先读取时也会由 BackofficeGrant 自动补齐（与 V117 的 /monitor、V139 的 /business/attendance 同一写法）。

-- ----------------------------
-- 目录：/business（业务，蓝图 §6 一级六项，ADR 0059 修订；V139 可能已建）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT 0,'业务',0,'/business','Layout','','',3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m
                  WHERE m.path='/business' AND m.parent_id=0 AND m.type=0 AND m.is_deleted=0);

-- ----------------------------
-- 目录：/business/hr（人事管理，挂业务下）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT b.id,'人事管理',0,'/business/hr','Layout','','',2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu b
WHERE b.path='/business' AND b.parent_id=0 AND b.type=0 AND b.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m
                  WHERE m.path='/business/hr' AND m.type=0 AND m.is_deleted=0);

-- ----------------------------
-- 页面：/business/hr/employee（员工档案，组件 business/hr/employee/index）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT d.id,'员工档案',1,'/business/hr/employee','business/hr/employee/index','','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu d
WHERE d.path='/business/hr' AND d.type=0 AND d.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu p
                  WHERE p.path='/business/hr/employee' AND p.type=1 AND p.is_deleted=0);

-- ----------------------------
-- 页面：/business/hr/change（异动记录，只读页）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT d.id,'异动记录',1,'/business/hr/change','business/hr/change/index','','',2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu d
WHERE d.path='/business/hr' AND d.type=0 AND d.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu p
                  WHERE p.path='/business/hr/change' AND p.type=1 AND p.is_deleted=0);

-- ----------------------------
-- 页面：/business/hr/contract（劳动合同）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT d.id,'劳动合同',1,'/business/hr/contract','business/hr/contract/index','','',3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu d
WHERE d.path='/business/hr' AND d.type=0 AND d.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu p
                  WHERE p.path='/business/hr/contract' AND p.type=1 AND p.is_deleted=0);

-- ----------------------------
-- 按钮点：员工档案页六个（新增/修改/删除/调岗/离职/再入职）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'新增员工',2,'','','hr:employee:add','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/hr/employee' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='hr:employee:add' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'修改员工',2,'','','hr:employee:edit','',2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/hr/employee' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='hr:employee:edit' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'删除员工',2,'','','hr:employee:remove','',3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/hr/employee' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='hr:employee:remove' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'员工调岗',2,'','','hr:employee:transfer','',4,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/hr/employee' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='hr:employee:transfer' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'员工离职',2,'','','hr:employee:resign','',5,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/hr/employee' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='hr:employee:resign' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'员工再入职',2,'','','hr:employee:rehire','',6,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/hr/employee' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='hr:employee:rehire' AND b.is_deleted=0);

-- ----------------------------
-- 按钮点：劳动合同页三个（新增/续签/终止）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'新增合同',2,'','','hr:contract:add','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/hr/contract' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='hr:contract:add' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'续签合同',2,'','','hr:contract:renew','',2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/hr/contract' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='hr:contract:renew' AND b.is_deleted=0);

INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'终止合同',2,'','','hr:contract:terminate','',3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/hr/contract' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='hr:contract:terminate' AND b.is_deleted=0);

-- ----------------------------
-- 显式补授 super_admin：授本次新增的两级目录/页面/按钮，不重授全量。
-- ----------------------------
INSERT INTO sys_role_menu (role_id,menu_id,create_time,update_time,is_deleted)
SELECT r.id,m.id,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_role r
JOIN sys_menu m ON m.is_deleted=0 AND (
       (m.type=0 AND m.path IN ('/business','/business/hr'))
    OR (m.type=1 AND m.path IN ('/business/hr/employee','/business/hr/change','/business/hr/contract'))
    OR (m.type=2 AND m.perms IN ('hr:employee:add','hr:employee:edit','hr:employee:remove',
                                 'hr:employee:transfer','hr:employee:resign','hr:employee:rehire',
                                 'hr:contract:add','hr:contract:renew','hr:contract:terminate'))
)
LEFT JOIN sys_role_menu existing
       ON existing.role_id=r.id
      AND existing.menu_id=m.id
      AND existing.is_deleted=0
WHERE r.role_code='super_admin'
  AND r.is_deleted=0
  AND existing.id IS NULL;

-- ----------------------------
-- 字典类型与数据：离职原因 hr_resign_reason（个人原因/家庭原因/合同到期/其他）
-- ----------------------------
INSERT INTO sys_dict_type (dict_name,dict_type,status,remark,create_time,update_time,is_deleted)
SELECT '离职原因','hr_resign_reason',1,'离职单原因（ADR 0071）',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type='hr_resign_reason');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'hr_resign_reason','个人原因','1',1,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='hr_resign_reason' AND dict_value='1');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'hr_resign_reason','家庭原因','2',2,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='hr_resign_reason' AND dict_value='2');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'hr_resign_reason','合同到期','3',3,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='hr_resign_reason' AND dict_value='3');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'hr_resign_reason','其他','9',4,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='hr_resign_reason' AND dict_value='9');
