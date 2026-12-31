-- 审批异常清单与受限改派（#602，P4b）：
-- 1) oa_process_exception 记录「无人可审阻断」的审批/节点/原因与修复状态（发起阻断 process_id 为空，
--    保留 applicant_id / process_template_id 供数据范围与重试识别；中途阻断 process_id 指向在途审批）。
-- 2) oa_process_record 增加原处理人列与原因列，受限改派留痕结构化记录新旧处理人、操作者与时间。
CREATE TABLE IF NOT EXISTS oa_process_exception (
  id BIGINT NOT NULL AUTO_INCREMENT,
  process_id BIGINT DEFAULT NULL,
  process_template_id BIGINT DEFAULT NULL,
  applicant_id BIGINT DEFAULT NULL,
  phase VARCHAR(16) NOT NULL,
  node_id VARCHAR(100) NOT NULL,
  node_name VARCHAR(200) DEFAULT NULL,
  reason VARCHAR(500) DEFAULT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
  create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
  update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
  is_deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);

CREATE INDEX idx_oa_process_exception_status ON oa_process_exception (status, phase);
CREATE INDEX idx_oa_process_exception_process ON oa_process_exception (process_id, status);

ALTER TABLE oa_process_record ADD COLUMN previous_user_id BIGINT DEFAULT NULL;
ALTER TABLE oa_process_record ADD COLUMN previous_user_name VARCHAR(200) DEFAULT NULL;
ALTER TABLE oa_process_record ADD COLUMN reason VARCHAR(500) DEFAULT NULL;
