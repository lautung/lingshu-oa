package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;

/**
 * 审批条件字段快照列（#576，ADR 0094）：发起时冻结本次判断所需的字段及取值，
 * 后续业务数据或模板变更不改变这份快照。幂等：按列存在性探测。
 */
public class V158__ProcessConditionSnapshot extends BaseJavaMigration {

    private static final String PROCESS_TABLE = "oa_process";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!MigrationSchemaSupport.hasColumn(connection, PROCESS_TABLE, "condition_snapshot")) {
            MigrationSchemaSupport.execute(connection,
                    "ALTER TABLE " + PROCESS_TABLE + " ADD COLUMN condition_snapshot TEXT");
        }
    }
}
