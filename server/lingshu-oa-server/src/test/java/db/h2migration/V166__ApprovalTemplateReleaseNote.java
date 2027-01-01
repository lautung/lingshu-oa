package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;

/**
 * 审批模板发布说明（#583，ADR 0093）：发布成功时记录发布人填写的版本发布说明，
 * 与发布人、时间、确认警告及模拟依据一并追溯制度变化。幂等：按列存在性探测。
 */
public class V166__ApprovalTemplateReleaseNote extends BaseJavaMigration {

    private static final String PUBLICATION_TABLE = "oa_process_template_publication";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!MigrationSchemaSupport.hasColumn(connection, PUBLICATION_TABLE, "release_note")) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + PUBLICATION_TABLE
                    + " ADD COLUMN release_note VARCHAR(500) DEFAULT NULL");
        }
    }
}
