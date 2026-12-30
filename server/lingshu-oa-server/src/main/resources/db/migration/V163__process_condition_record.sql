-- 审批条件判断记录（#580，ADR 0094）。
--
-- 真实 Flowable 分流每经过一个条件节点追加一条：冻结当时适用的模板版本（版本行 id、
-- 模板层 id、版本号与模板名称快照）、条件节点、参与判断的字段及值、判断结果、命中分支与时间。
-- 只追加，不提供改写或删除接口；模板改版、发布新版本都不改动历史行。
-- 敏感值在读取展示时按字段/取值脱敏，原始记录用于审计与不可变解释。
CREATE TABLE IF NOT EXISTS oa_process_condition_record (
  id BIGINT NOT NULL AUTO_INCREMENT,
  process_id BIGINT NOT NULL,
  template_version_id BIGINT DEFAULT NULL,
  template_definition_id BIGINT DEFAULT NULL,
  template_version_no INT DEFAULT NULL,
  template_name VARCHAR(200) DEFAULT NULL,
  condition_node_id VARCHAR(100) NOT NULL,
  condition_node_name VARCHAR(200) DEFAULT NULL,
  field_values MEDIUMTEXT,
  selected_branch_id VARCHAR(100) DEFAULT NULL,
  selected_branch_name VARCHAR(200) DEFAULT NULL,
  default_branch TINYINT NOT NULL DEFAULT 0,
  evaluations MEDIUMTEXT,
  decided_at DATETIME DEFAULT NULL,
  create_time DATETIME DEFAULT NULL,
  update_time DATETIME DEFAULT NULL,
  is_deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uk_process_condition_node
  ON oa_process_condition_record (process_id, condition_node_id);

CREATE INDEX idx_process_condition_process
  ON oa_process_condition_record (process_id, decided_at);
