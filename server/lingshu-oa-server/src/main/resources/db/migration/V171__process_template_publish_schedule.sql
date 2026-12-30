-- 审批模板预约发布（#604，审批二期 P5b）。
--
-- 发布人可立即发布或按 UTC+8 预约发布：预约行锁定唯一未发布版本（active_slot 唯一索引保证
-- 同一版本同时最多一条待执行预约），到期由 Spring 调度复验通过才切换当前生效版本。
-- 失败保留原生效版本并记录原因（后台提醒），取消后可编辑；已执行/失败/取消行保留为历史。
CREATE TABLE IF NOT EXISTS oa_process_template_publish_schedule (
  id BIGINT NOT NULL AUTO_INCREMENT,
  template_id BIGINT NOT NULL,
  process_template_id BIGINT NOT NULL,
  scheduled_at DATETIME NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  operator_id BIGINT DEFAULT NULL,
  revision INT NOT NULL DEFAULT 0,
  confirmed_warnings TEXT,
  release_note VARCHAR(500) DEFAULT NULL,
  executed_at DATETIME DEFAULT NULL,
  failure_reason VARCHAR(500) DEFAULT NULL,
  active_slot BIGINT GENERATED ALWAYS AS (
    CASE WHEN status = 'PENDING' AND is_deleted = 0 THEN process_template_id ELSE NULL END
  ),
  create_time DATETIME DEFAULT NULL,
  update_time DATETIME DEFAULT NULL,
  is_deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uk_process_template_publish_schedule_active
  ON oa_process_template_publish_schedule (active_slot);

CREATE INDEX idx_process_template_publish_schedule_due
  ON oa_process_template_publish_schedule (status, scheduled_at);

CREATE INDEX idx_process_template_publish_schedule_version
  ON oa_process_template_publish_schedule (process_template_id, id);
