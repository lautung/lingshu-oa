package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;

/**
 * 审批模板发布记录补充检查证据（#582，ADR 0095）：记录发布人、发布人确认的风险警告 code
 * 列表、作为发布依据的成功模拟记录 id 与内容指纹，便于追溯「发布时核对的是哪一份模拟与哪些确认」。
 * 幂等：按列存在性探测。
 */
public class V165__ApprovalTemplatePublishEvidence extends BaseJavaMigration {

    private static final String PUBLICATION_TABLE = "oa_process_template_publication";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!MigrationSchemaSupport.hasColumn(connection, PUBLICATION_TABLE, "published_by")) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + PUBLICATION_TABLE
                    + " ADD COLUMN published_by BIGINT DEFAULT NULL");
        }
        if (!MigrationSchemaSupport.hasColumn(connection, PUBLICATION_TABLE, "confirmed_warnings")) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + PUBLICATION_TABLE
                    + " ADD COLUMN confirmed_warnings TEXT");
        }
        if (!MigrationSchemaSupport.hasColumn(connection, PUBLICATION_TABLE, "simulation_id")) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + PUBLICATION_TABLE
                    + " ADD COLUMN simulation_id BIGINT DEFAULT NULL");
        }
        if (!MigrationSchemaSupport.hasColumn(connection, PUBLICATION_TABLE, "content_fingerprint")) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + PUBLICATION_TABLE
                    + " ADD COLUMN content_fingerprint VARCHAR(64) DEFAULT NULL");
        }
    }
}
