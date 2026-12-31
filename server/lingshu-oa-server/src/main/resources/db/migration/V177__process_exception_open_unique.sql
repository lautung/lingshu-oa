-- 审批异常阻断 OPEN 唯一键（评审 5107757277）：
-- 发起阶段阻断 process_id 为空，按「申请人 + 模板版本 + 阶段 + 节点」去重；中途阻断按
-- 「审批 + 阶段 + 节点」去重。并发 REQUIRES_NEW 落库此前仅靠普通 SELECT 查重，可产生重复
-- OPEN 行；这里用生成列 open_key 做唯一约束兜底，仅 OPEN 且未删行参与唯一性判断。
ALTER TABLE oa_process_exception
  ADD COLUMN open_key VARCHAR(255) GENERATED ALWAYS AS (
    CASE WHEN status = 'OPEN' AND is_deleted = 0
      THEN CONCAT(COALESCE(process_id, 0), ':', COALESCE(applicant_id, 0), ':',
                  COALESCE(process_template_id, 0), ':', phase, ':', node_id)
      ELSE NULL END
  );

-- 迁移前若已存在并发的重复 OPEN 行，保留每组最新一行，其余置为 RESOLVED 以便建唯一索引。
UPDATE oa_process_exception
SET status = 'RESOLVED'
WHERE status = 'OPEN' AND is_deleted = 0
  AND id NOT IN (
    SELECT keep_id FROM (
      SELECT MAX(id) AS keep_id
      FROM oa_process_exception
      WHERE status = 'OPEN' AND is_deleted = 0
      GROUP BY open_key
    ) kept
  );

CREATE UNIQUE INDEX uk_oa_process_exception_open ON oa_process_exception (open_key);
