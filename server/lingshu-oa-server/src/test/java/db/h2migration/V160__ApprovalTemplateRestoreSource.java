package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;

/**
 * 审批模板恢复来源列（#570，ADR 0093）：从历史版本恢复生成的新版本记录来源版本 id 与版本号，
 * 随版本行永久保留并在历史列表/详情展示。幂等：按列存在性探测。
 */
public class V160__ApprovalTemplateRestoreSource extends BaseJavaMigration {

    private static final String TEMPLATE_TABLE = "oa_process_template";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!MigrationSchemaSupport.hasColumn(connection, TEMPLATE_TABLE, "restored_from_version_id")) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + TEMPLATE_TABLE
                    + " ADD COLUMN restored_from_version_id BIGINT DEFAULT NULL");
        }
        if (!MigrationSchemaSupport.hasColumn(connection, TEMPLATE_TABLE, "restored_from_version_no")) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + TEMPLATE_TABLE
                    + " ADD COLUMN restored_from_version_no INT DEFAULT NULL");
        }
    }
}
