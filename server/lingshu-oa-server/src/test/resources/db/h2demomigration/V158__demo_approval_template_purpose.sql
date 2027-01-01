-- 演示通用审批模板在旧种子中明确是无业务映射的通用审批（#566）：
-- 迁移把无映射旧记录保守标成 UNKNOWN 待核实，这里只把演示模板的用途确认成 GENERAL，
-- 让演示栈的通用审批入口可用；不影响任何真实旧记录。
UPDATE oa_process_template_def
SET purpose = 'GENERAL', update_time = CURRENT_TIMESTAMP
WHERE purpose = 'UNKNOWN'
  AND id IN (
    SELECT t.template_id FROM oa_process_template t
    WHERE t.process_definition_key = 'demoApproval' AND t.template_id IS NOT NULL
  );
