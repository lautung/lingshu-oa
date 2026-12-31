-- 审批模拟场景（#605，审批二期 P6a）。
--
-- 授权模拟人员保存手填测试输入与模拟申请人：场景按模板/版本维度归属（template_id 为模板层，
-- process_template_id 为保存时版本），批量重跑时复用只读模拟服务（真实条件判断与审批人解析、
-- 数据范围、不产生真实任务/通知/业务回写），并把上一次结果留作路径差异比对基准。
-- 基准结果只是对比材料，发布检查仍只认 oa_process_template_simulation 中当前内容指纹的
-- 成功模拟；旧内容/旧版本的场景结果不能作为新版发布依据。
CREATE TABLE IF NOT EXISTS oa_process_template_simulation_scenario (
  id BIGINT NOT NULL AUTO_INCREMENT,
  template_id BIGINT DEFAULT NULL,
  process_template_id BIGINT NOT NULL,
  name VARCHAR(100) NOT NULL,
  applicant_id BIGINT NOT NULL,
  operator_id BIGINT DEFAULT NULL,
  test_data MEDIUMTEXT,
  last_simulation_id BIGINT DEFAULT NULL,
  last_template_version_id BIGINT DEFAULT NULL,
  last_content_fingerprint CHAR(64) NOT NULL DEFAULT '',
  last_success TINYINT DEFAULT NULL,
  last_result MEDIUMTEXT,
  last_error_message VARCHAR(500) DEFAULT NULL,
  last_run_time DATETIME DEFAULT NULL,
  create_time DATETIME DEFAULT NULL,
  update_time DATETIME DEFAULT NULL,
  is_deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);

CREATE INDEX idx_process_template_simulation_scenario_version
  ON oa_process_template_simulation_scenario (process_template_id, create_time);

CREATE INDEX idx_process_template_simulation_scenario_template
  ON oa_process_template_simulation_scenario (template_id, create_time);
