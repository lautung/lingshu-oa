-- 审批任务超时与自动催办（#603，审批二期 P5a）。
--
-- 节点办理时限随发布产物冻结进 oa-approvers.json 的 timeLimitHours；任务创建时按收到时间
-- 加自然小时数算出到期时刻落一行（每个引擎任务独立一行，并行路径与会签实例各自计时）。
-- 到期由 Spring 调度扫描并写 AUTO_URGE 账本；last_auto_urge_at 记录最近一次自动催办时刻，
-- 扫描侧以「未关闭 且 已到期 且 未在 24 小时内自动催办过」选行，再用条件更新抢占，保证
-- 多实例并发扫描时同一任务同一窗口只生效一次。任务完成/审批终态后由扫描侧写入 closed_at。
CREATE TABLE IF NOT EXISTS oa_process_task_timeout (
  id BIGINT NOT NULL AUTO_INCREMENT,
  process_id BIGINT NOT NULL,
  task_id VARCHAR(128) NOT NULL,
  node_key VARCHAR(100) DEFAULT NULL,
  time_limit_hours INT NOT NULL,
  due_at DATETIME NOT NULL,
  last_auto_urge_at DATETIME DEFAULT NULL,
  closed_at DATETIME DEFAULT NULL,
  create_time DATETIME DEFAULT NULL,
  update_time DATETIME DEFAULT NULL,
  is_deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uk_process_task_timeout_task ON oa_process_task_timeout (task_id);
CREATE INDEX idx_process_task_timeout_due ON oa_process_task_timeout (closed_at, due_at);
CREATE INDEX idx_process_task_timeout_process ON oa_process_task_timeout (process_id);
