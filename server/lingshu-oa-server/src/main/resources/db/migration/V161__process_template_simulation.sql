-- 审批只读模拟运行记录（#581，ADR 0095）。
--
-- 每次模拟运行（成功或失败）保留一条：关联已保存的模板版本 id、本次内容指纹（指纹由服务端
-- 按版本内容计算，#582 据此判定「至少一次有效成功模拟」与变更后失效）、申请人、操作人与
-- 输入/输出 JSON。模拟不产生真实审批、待办、通知或业务回写，本表是模拟唯一的持久化结果。
CREATE TABLE IF NOT EXISTS oa_process_template_simulation (
  id BIGINT NOT NULL AUTO_INCREMENT,
  process_template_id BIGINT NOT NULL,
  template_id BIGINT DEFAULT NULL,
  content_fingerprint CHAR(64) NOT NULL,
  applicant_id BIGINT NOT NULL,
  operator_id BIGINT DEFAULT NULL,
  test_data MEDIUMTEXT,
  result MEDIUMTEXT,
  success TINYINT NOT NULL DEFAULT 0,
  error_message VARCHAR(500) DEFAULT NULL,
  create_time DATETIME DEFAULT NULL,
  update_time DATETIME DEFAULT NULL,
  is_deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);

CREATE INDEX idx_process_template_simulation_version
  ON oa_process_template_simulation (process_template_id, create_time);
