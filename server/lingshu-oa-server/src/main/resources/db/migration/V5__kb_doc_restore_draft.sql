CREATE TABLE kb_doc_restore_draft (
    doc_id BIGINT PRIMARY KEY,
    draft_id VARCHAR(36) NOT NULL,
    base_revision INTEGER NOT NULL,
    base_attachment_ids TEXT NOT NULL,
    source_version_no INTEGER NOT NULL,
    title TEXT NOT NULL,
    content TEXT,
    image_ids TEXT NOT NULL,
    attachment_ids TEXT NOT NULL,
    created_by BIGINT NOT NULL
);
