-- 审批整实例拒绝收尾（#598）：未决加签任务在审批终态被销毁时记录取消原因，
-- 与引擎任务历史的删除原因同口径（拒绝「审批被拒绝」/撤回「申请人撤回」）。
ALTER TABLE oa_process_add_sign_task ADD COLUMN cancel_reason VARCHAR(255) DEFAULT NULL;
