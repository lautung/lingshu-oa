package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;

/**
 * 审批模板修订列（#574，ADR 0095）：保存与发布都以编辑时读取的修订做乐观锁核对，
 * 成功后修订递增。既有行与旧数据默认 revision = 0；幂等：按列存在性探测。
 */
public class V164__ApprovalTemplateRevision extends BaseJavaMigration {

    private static final String TEMPLATE_TABLE = "oa_process_template";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!MigrationSchemaSupport.hasColumn(connection, TEMPLATE_TABLE, "revision")) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + TEMPLATE_TABLE
                    + " ADD COLUMN revision INT NOT NULL DEFAULT 0");
        }
    }
}
