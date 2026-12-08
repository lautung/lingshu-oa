-- 报销底座菜单、费用类型字典与财务角色种子（#383，ADR 0072 §种子草案）。
--
-- 由 V145 Java 迁移执行：复用（必要时新建）业务一级目录 /business、新增报销管理目录
-- /business/expense、两页（报销台账 /business/expense/ledger、报销统计 /business/expense/stat）
-- 与付款按钮点（expense:claim:pay），显式补授 super_admin；种入字典 expense_type 六项；
-- 种入 finance 角色（data_scope=1 全部），授予报销台账/统计两页与付款按钮，不绑定任何账号。
-- 页面路径是绝对路径（V111 规则）；按钮行 path/component 为空，perms 必填且唯一。
-- 统计页只读，按 ADR 0072 不设按钮点；「我的报销」是办事面（登录即有），不进后台菜单。
-- 所有插入都以 NOT EXISTS 守住，空库与既有库重复执行都不会多出行。

-- ----------------------------
-- 目录：/business（业务，蓝图 §6 一级六项，ADR 0059 修订；V139/V143 可能已建）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT 0,'业务',0,'/business','Layout','','',3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m
                  WHERE m.path='/business' AND m.parent_id=0 AND m.type=0 AND m.is_deleted=0);

-- ----------------------------
-- 目录：/business/expense（报销管理，挂业务下）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT b.id,'报销管理',0,'/business/expense','Layout','','',4,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu b
WHERE b.path='/business' AND b.parent_id=0 AND b.type=0 AND b.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m
                  WHERE m.path='/business/expense' AND m.type=0 AND m.is_deleted=0);

-- ----------------------------
-- 页面：/business/expense/ledger（报销台账，组件 business/expense/ledger/index）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT d.id,'报销台账',1,'/business/expense/ledger','business/expense/ledger/index','','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu d
WHERE d.path='/business/expense' AND d.type=0 AND d.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu p
                  WHERE p.path='/business/expense/ledger' AND p.type=1 AND p.is_deleted=0);

-- ----------------------------
-- 页面：/business/expense/stat（报销统计，只读页，无按钮点）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT d.id,'报销统计',1,'/business/expense/stat','business/expense/stat/index','','',2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu d
WHERE d.path='/business/expense' AND d.type=0 AND d.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu p
                  WHERE p.path='/business/expense/stat' AND p.type=1 AND p.is_deleted=0);

-- ----------------------------
-- 按钮点：报销台账页一个（付款登记/撤销）
-- ----------------------------
INSERT INTO sys_menu (parent_id,name,type,path,component,perms,icon,sort_value,status,create_time,update_time,is_deleted)
SELECT p.id,'付款登记',2,'','','expense:claim:pay','',1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_menu p
WHERE p.path='/business/expense/ledger' AND p.type=1 AND p.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_menu b
                  WHERE b.perms='expense:claim:pay' AND b.is_deleted=0);

-- ----------------------------
-- 显式补授 super_admin：授本次新增的两级目录/页面/按钮，不重授全量。
-- ----------------------------
INSERT INTO sys_role_menu (role_id,menu_id,create_time,update_time,is_deleted)
SELECT r.id,m.id,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_role r
JOIN sys_menu m ON m.is_deleted=0 AND (
       (m.type=0 AND m.path IN ('/business','/business/expense'))
    OR (m.type=1 AND m.path IN ('/business/expense/ledger','/business/expense/stat'))
    OR (m.type=2 AND m.perms IN ('expense:claim:pay'))
)
LEFT JOIN sys_role_menu existing
       ON existing.role_id=r.id
      AND existing.menu_id=m.id
      AND existing.is_deleted=0
WHERE r.role_code='super_admin'
  AND r.is_deleted=0
  AND existing.id IS NULL;

-- ----------------------------
-- 字典类型与数据：费用类型 expense_type（交通/餐饮/住宿/办公/通讯/其他）
-- ----------------------------
INSERT INTO sys_dict_type (dict_name,dict_type,status,remark,create_time,update_time,is_deleted)
SELECT '费用类型','expense_type',1,'报销明细费用类型（ADR 0072）',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type='expense_type');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'expense_type','交通','1',1,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='expense_type' AND dict_value='1');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'expense_type','餐饮','2',2,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='expense_type' AND dict_value='2');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'expense_type','住宿','3',3,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='expense_type' AND dict_value='3');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'expense_type','办公','4',4,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='expense_type' AND dict_value='4');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'expense_type','通讯','5',5,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='expense_type' AND dict_value='5');

INSERT INTO sys_dict_data (dict_type,dict_label,dict_value,sort_value,status,remark,create_time,update_time,is_deleted)
SELECT 'expense_type','其他','9',6,1,'',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data
                  WHERE dict_type='expense_type' AND dict_value='9');

-- ----------------------------
-- 角色：finance（财务，数据范围全部 1 = 全部），授予报销台账/统计两页与付款按钮。
-- 只建角色不绑账号：分配给谁由管理员在角色页决定（ADR 0072）。
-- data_scope 列由 V110 加在 sys_role 上。
-- ----------------------------
INSERT INTO sys_role (role_name,role_code,description,data_scope,create_time,update_time,is_deleted)
SELECT '财务','finance','报销台账/统计与付款登记（ADR 0072）',1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
WHERE NOT EXISTS (SELECT 1 FROM sys_role r WHERE r.role_code='finance' AND r.is_deleted=0);

INSERT INTO sys_role_menu (role_id,menu_id,create_time,update_time,is_deleted)
SELECT r.id,m.id,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
FROM sys_role r
JOIN sys_menu m ON m.is_deleted=0 AND (
       (m.type=0 AND m.path IN ('/business','/business/expense'))
    OR (m.type=1 AND m.path IN ('/business/expense/ledger','/business/expense/stat'))
    OR (m.type=2 AND m.perms IN ('expense:claim:pay'))
)
LEFT JOIN sys_role_menu existing
       ON existing.role_id=r.id
      AND existing.menu_id=m.id
      AND existing.is_deleted=0
WHERE r.role_code='finance'
  AND r.is_deleted=0
  AND existing.id IS NULL;
