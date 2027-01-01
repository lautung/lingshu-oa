-- 演示知识库版本基线回填（#640 T08 / #648，ADR 0110）。
--
-- demo-migration 与 db/migration 共用同一个 Flyway history（见 V141 头注释）。V150 演示种子直接
-- INSERT 已发布 kb_doc，而 V4 的存量回填在它之前执行、覆盖不到演示文档；这里对演示文档补齐 V1
-- 基线，使演示栈里已发布文档的 current_version 与 kb_doc_version 与真实升级路径一致。
--
-- 与 V4 共用同一段回填语义：只对「已发布且尚无任何版本行」的文档生效（NOT EXISTS 守卫），
-- 重放不新增行；回填摘要与运行时 KbDocVersionDigest.of 同一规范形。

WITH backfilled AS (
  INSERT INTO kb_doc_version (doc_id, version_no, title, content, image_ids, attachment_ids,
                              content_digest, editor_id, publish_time, change_note, create_time)
  SELECT d.id,
         1,
         d.title,
         d.content,
         (SELECT COALESCE('[' || string_agg(i.id::text, ',' ORDER BY i.id) || ']', '[]')
            FROM kb_image i WHERE i.doc_id = d.id),
         (SELECT COALESCE('[' || string_agg(a.id::text, ',' ORDER BY a.id) || ']', '[]')
            FROM oa_attachment a
           WHERE a.business_type = 'kb.doc' AND a.business_id = d.id
             AND a.status = 'ATTACHED' AND a.is_deleted = 0),
         encode(sha256(convert_to(
             d.title || E'\n' || COALESCE(d.content, '') || E'\n'
             || (SELECT COALESCE('[' || string_agg(i.id::text, ',' ORDER BY i.id) || ']', '[]')
                  FROM kb_image i WHERE i.doc_id = d.id) || E'\n'
             || (SELECT COALESCE('[' || string_agg(a.id::text, ',' ORDER BY a.id) || ']', '[]')
                  FROM oa_attachment a
                 WHERE a.business_type = 'kb.doc' AND a.business_id = d.id
                   AND a.status = 'ATTACHED' AND a.is_deleted = 0),
             'UTF8')), 'hex'),
         d.updated_by,
         COALESCE(d.publish_time, d.update_time, CURRENT_TIMESTAMP),
         '历史发布基线',
         CURRENT_TIMESTAMP
  FROM kb_doc d
  WHERE d.node_type = 'DOC' AND d.status = 1 AND d.is_deleted = 0
    AND NOT EXISTS (SELECT 1 FROM kb_doc_version v WHERE v.doc_id = d.id)
  RETURNING id, doc_id
)
INSERT INTO oa_attachment (owner_user_id, storage_id, object_key, file_name, content_type, size_bytes,
                           status, business_type, business_id, create_time, update_time)
SELECT a.owner_user_id, gen_random_uuid()::text, a.object_key, a.file_name, a.content_type, a.size_bytes,
       'ATTACHED', 'kb.doc.version', b.id, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM backfilled b
JOIN oa_attachment a ON a.business_type = 'kb.doc' AND a.business_id = b.doc_id
                    AND a.status = 'ATTACHED' AND a.is_deleted = 0
WHERE NOT EXISTS (SELECT 1 FROM oa_attachment c
                   WHERE c.business_type = 'kb.doc.version' AND c.business_id = b.id
                     AND c.object_key = a.object_key AND c.is_deleted = 0);

UPDATE kb_doc d
   SET current_version = 1
 WHERE d.current_version = 0
   AND EXISTS (SELECT 1 FROM kb_doc_version v WHERE v.doc_id = d.id AND v.version_no = 1);
