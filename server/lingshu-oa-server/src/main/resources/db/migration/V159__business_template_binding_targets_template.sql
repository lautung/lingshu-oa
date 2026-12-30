-- 业务模板绑定改指模板层（#567，ADR 0093）：oa_business_template.process_template_id 原来存的是
-- oa_process_template（版本层）的 id；模板层 oa_process_template_def 引入后，每种业务的绑定对象
-- 统一改为模板 id（发起时取该模板的当前生效版本）。旧映射按其版本行的 template_id 原子改写，
-- 只处理能确认对应模板层的值；无法确认的行保持不变（发起侧按「无有效绑定」明确拒绝）。
UPDATE oa_business_template
SET process_template_id = (
  SELECT t.template_id
  FROM oa_process_template t
  WHERE t.id = oa_business_template.process_template_id
)
WHERE EXISTS (
  SELECT 1
  FROM oa_process_template t
  WHERE t.id = oa_business_template.process_template_id
    AND t.template_id IS NOT NULL
);

-- 旧迁移已把有业务映射的旧记录标为 BUSINESS 并带上 business_type（V157）；这里再按绑定表
-- 补齐模板层业务类型，避免绑定改写后 def.business_type 与绑定不一致。只处理业务类型为空
-- 的行，不覆盖管理员已确认的用途或业务类型。
UPDATE oa_process_template_def
SET business_type = COALESCE(
      business_type,
      (SELECT b.business_type FROM oa_business_template b
       WHERE b.process_template_id = oa_process_template_def.id ORDER BY b.business_type LIMIT 1)
    )
WHERE business_type IS NULL
  AND id IN (SELECT process_template_id FROM oa_business_template);
