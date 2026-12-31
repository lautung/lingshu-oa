-- 审批异常清单在途审批分页扫描索引（评审 OCR2 S7）：
-- 按 (is_deleted, status, id) 支持 WHERE is_deleted = 0 AND status = 1 AND id < ? ORDER BY id DESC LIMIT ?，
-- 避免历史审批累积后全表扫描。
CREATE INDEX idx_oa_process_status_id ON oa_process (is_deleted, status, id);
