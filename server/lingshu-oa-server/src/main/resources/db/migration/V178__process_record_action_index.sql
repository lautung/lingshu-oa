-- 审批异常改派留痕查询索引（评审 5107757272）：
-- 按 action_type 过滤 + id 倒序分页并 join oa_process 做数据范围过滤，此前无 action_type 索引会全表扫描。
CREATE INDEX idx_oa_process_record_action ON oa_process_record (action_type, id);
