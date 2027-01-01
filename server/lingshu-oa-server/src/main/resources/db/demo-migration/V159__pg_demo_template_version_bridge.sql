-- PostgreSQL 演示路径的模板版本层桥接（#639 T01）。
--
-- 来源：MySQL 路径里 V157（模板版本层回填）、V158（demoApproval 用途订正）、
-- V159（业务模板绑定改指模板层）在 demo 迁移之后收口了演示模板；PostgreSQL 路径的
-- base V1 基线已内置这些迁移对基础模板的最终结果，但演示迁移（V100/V141/V144/V146/V148）
-- 仍按旧结构插入 oa_process_template，因此这里补做等价收口：
--   1. 为 template_id IS NULL 的演示模板逐条建立 oa_process_template_def，并回填
--      template_id / version_no / process_source；
--   2. 业务模板绑定（oa_business_template）从版本行 id 改指模板层 id，并补齐 def.business_type；
--   3. 把无业务映射的 demoApproval 模板用途定为 GENERAL。
-- 与 V157 一样幂等：只处理 template_id IS NULL 的行，重复执行不再新增模板层记录。

DO $$
DECLARE
  legacy RECORD;
  mapped_business_type TEXT;
  new_def_id BIGINT;
BEGIN
  FOR legacy IN
    SELECT * FROM oa_process_template WHERE template_id IS NULL ORDER BY id
  LOOP
    SELECT b.business_type INTO mapped_business_type
    FROM oa_business_template b
    WHERE b.process_template_id = legacy.id AND b.is_deleted = 0
    ORDER BY b.business_type
    LIMIT 1;
    INSERT INTO oa_process_template_def
      (name, icon_url, process_type_id, description, purpose, business_type, enabled,
       current_version_id, create_time, update_time, is_deleted)
    VALUES
      (legacy.name, legacy.icon_url, legacy.process_type_id, legacy.description,
       CASE WHEN mapped_business_type IS NOT NULL THEN 'BUSINESS' ELSE 'UNKNOWN' END,
       mapped_business_type, 1, NULL,
       legacy.create_time, legacy.update_time, legacy.is_deleted)
    RETURNING id INTO new_def_id;
    UPDATE oa_process_template
    SET template_id = new_def_id, version_no = 1, process_source = 'UPLOAD'
    WHERE id = legacy.id;
    IF legacy.is_deleted = 0 AND legacy.status = 1 THEN
      UPDATE oa_process_template_def SET current_version_id = legacy.id WHERE id = new_def_id;
    END IF;
  END LOOP;
END $$;

-- V159：业务模板绑定改指模板层。
UPDATE oa_business_template b
SET process_template_id = (
  SELECT t.template_id FROM oa_process_template t WHERE t.id = b.process_template_id
)
WHERE EXISTS (
  SELECT 1 FROM oa_process_template t
  WHERE t.id = b.process_template_id AND t.template_id IS NOT NULL
);

-- V159：按绑定表补齐模板层业务类型。
UPDATE oa_process_template_def d
SET business_type = COALESCE(d.business_type, (
  SELECT b.business_type FROM oa_business_template b
  WHERE b.process_template_id = d.id ORDER BY b.business_type LIMIT 1
))
WHERE d.business_type IS NULL
  AND d.id IN (SELECT process_template_id FROM oa_business_template);

-- V158：演示通用审批模板用途由 UNKNOWN 订正为 GENERAL。
UPDATE oa_process_template_def d
SET purpose = 'GENERAL', update_time = CURRENT_TIMESTAMP
WHERE d.purpose = 'UNKNOWN'
  AND d.id IN (
    SELECT t.template_id FROM oa_process_template t
    WHERE t.process_definition_key = 'demoApproval' AND t.template_id IS NOT NULL
  );
