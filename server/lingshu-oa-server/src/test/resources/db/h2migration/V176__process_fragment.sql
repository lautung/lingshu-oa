-- 审批流程片段（#609，审批二期 P8a）。
--
-- 管理员把连续审批节点或条件分支保存为可复用的流程片段：definition 存节点/条件/审批方式/
-- 办理时限/备用审批人等完整结构快照（JSON，与可视化设计定义同形），不引用子流程；
-- 在其它模板插入时由服务端生成全新节点/分支标识的独立副本，修改片段或任一副本互不影响。
CREATE TABLE IF NOT EXISTS oa_process_fragment (
  id BIGINT NOT NULL AUTO_INCREMENT,
  name VARCHAR(100) NOT NULL,
  definition MEDIUMTEXT NOT NULL,
  created_by BIGINT DEFAULT NULL,
  create_time DATETIME DEFAULT NULL,
  update_time DATETIME DEFAULT NULL,
  is_deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
);

CREATE INDEX idx_process_fragment_created_by ON oa_process_fragment (created_by);
