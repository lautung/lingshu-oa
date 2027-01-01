package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 报销底座（#383，ADR 0072）：三张报销表 + 索引 + {@code oa_attachment} 业务键列与索引
 * + 报销菜单（/business/expense 目录/两页/付款按钮）/ {@code expense_type} 字典 /
 * {@code finance} 角色种子。
 *
 * <p>建表用 {@code CREATE TABLE IF NOT EXISTS} 已是幂等；MySQL 8 不支持
 * {@code CREATE INDEX IF NOT EXISTS}，索引先查元数据再建（与 V139/V143 同一纪律）。
 * {@code oa_attachment} 加列同样先查列元数据，保证空库与既有库都能重复执行。
 * 菜单/字典/角色行是纯 DML，放 {@code db/seed/expense_menu_v145.sql}，全部由
 * {@code NOT EXISTS} 守住。
 *
 * <p>本票只落结构与种子，报销单/明细/发票 CRUD、审批闭环、台账统计与演示种子归后续票
 * （#384/#385/#386/#387）。
 */
public class V145__ExpenseSchemaAndMenu extends BaseJavaMigration {

    private static final String SEED_RESOURCE = "db/seed/expense_menu_v145.sql";

    private static final String CLAIM_TABLE = """
            CREATE TABLE IF NOT EXISTS expense_claim (
              id BIGINT NOT NULL AUTO_INCREMENT,
              applicant_id BIGINT NOT NULL,
              dept_id BIGINT NOT NULL,
              reason VARCHAR(255) DEFAULT NULL,
              total_amount DECIMAL(14,2) NOT NULL DEFAULT 0.00,
              status TINYINT NOT NULL DEFAULT 0,
              submit_time DATETIME DEFAULT NULL,
              finish_time DATETIME DEFAULT NULL,
              pay_status TINYINT NOT NULL DEFAULT 0,
              paid_time DATETIME DEFAULT NULL,
              paid_by BIGINT DEFAULT NULL,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    private static final String ITEM_TABLE = """
            CREATE TABLE IF NOT EXISTS expense_claim_item (
              id BIGINT NOT NULL AUTO_INCREMENT,
              claim_id BIGINT NOT NULL,
              expense_date DATE NOT NULL,
              expense_type VARCHAR(64) NOT NULL,
              amount DECIMAL(14,2) NOT NULL,
              description VARCHAR(255) DEFAULT NULL,
              invoice_id BIGINT DEFAULT NULL,
              sort_no INT NOT NULL DEFAULT 0,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    private static final String INVOICE_TABLE = """
            CREATE TABLE IF NOT EXISTS expense_invoice (
              id BIGINT NOT NULL AUTO_INCREMENT,
              claim_id BIGINT NOT NULL,
              invoice_no VARCHAR(64) DEFAULT NULL,
              invoice_code VARCHAR(64) DEFAULT NULL,
              amount DECIMAL(14,2) DEFAULT NULL,
              invoice_date DATE DEFAULT NULL,
              remark VARCHAR(255) DEFAULT NULL,
              sort_no INT NOT NULL DEFAULT 0,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    /** 索引名 → 建索引语句（表 ADR 0072 表结构草案，只加不改）。 */
    private static final String[][] INDEXES = {
            {"idx_expense_claim_applicant_status",
                    "CREATE INDEX idx_expense_claim_applicant_status "
                            + "ON expense_claim (applicant_id, status)"},
            {"idx_expense_claim_dept_status",
                    "CREATE INDEX idx_expense_claim_dept_status ON expense_claim (dept_id, status)"},
            {"idx_expense_claim_status_submit",
                    "CREATE INDEX idx_expense_claim_status_submit ON expense_claim (status, submit_time)"},
            {"idx_expense_item_claim",
                    "CREATE INDEX idx_expense_item_claim ON expense_claim_item (claim_id)"},
            {"idx_expense_item_invoice",
                    "CREATE INDEX idx_expense_item_invoice ON expense_claim_item (invoice_id)"},
            {"idx_expense_item_type_date",
                    "CREATE INDEX idx_expense_item_type_date "
                            + "ON expense_claim_item (expense_type, expense_date)"},
            {"idx_expense_invoice_claim",
                    "CREATE INDEX idx_expense_invoice_claim ON expense_invoice (claim_id)"},
            {"idx_oa_attachment_business",
                    "CREATE INDEX idx_oa_attachment_business "
                            + "ON oa_attachment (business_type, business_id)"},
    };

    private static final String[] TABLES = {
            "expense_claim", "expense_claim_item", "expense_invoice"};

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        try (Statement statement = connection.createStatement()) {
            statement.execute(CLAIM_TABLE);
            statement.execute(ITEM_TABLE);
            statement.execute(INVOICE_TABLE);
        }
        // 业务键两列（ADR 0072）：与 oa_process 的 business_type/business_id 同形，
        // 加列先查列元数据，重复执行不报错。
        addColumnIfMissing(connection, "oa_attachment", "business_type", "VARCHAR(64) DEFAULT NULL");
        addColumnIfMissing(connection, "oa_attachment", "business_id", "BIGINT DEFAULT NULL");
        for (String[] index : INDEXES) {
            if (!hasIndex(connection, index[0])) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(index[1]);
                }
            }
        }
        ScriptUtils.executeSqlScript(connection, new ClassPathResource(SEED_RESOURCE));
    }

    private void addColumnIfMissing(Connection connection, String table, String column, String definition)
            throws SQLException {
        if (!hasColumn(connection, table, column)) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
            }
        }
    }

    private boolean hasColumn(Connection connection, String table, String column) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        try (ResultSet columns = metaData.getColumns(connection.getCatalog(), null, null, null)) {
            while (columns.next()) {
                if (table.equalsIgnoreCase(columns.getString("TABLE_NAME"))
                        && column.equalsIgnoreCase(columns.getString("COLUMN_NAME"))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * H2 的索引在元数据里挂在表上，MySQL 挂在 catalog 上；按索引名在四张表上各找一遍即可
     * （索引名全库唯一，与 V139/V143 同一写法）。
     */
    private boolean hasIndex(Connection connection, String indexName) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        for (String table : TABLES) {
            if (hasIndexOnTable(metaData, connection, table, indexName)) {
                return true;
            }
        }
        return hasIndexOnTable(metaData, connection, "oa_attachment", indexName);
    }

    private boolean hasIndexOnTable(DatabaseMetaData metaData, Connection connection,
                                    String table, String indexName) throws SQLException {
        try (ResultSet indexes = metaData.getIndexInfo(
                connection.getCatalog(), null, table, false, false)) {
            while (indexes.next()) {
                String name = indexes.getString("INDEX_NAME");
                if (name != null && name.equalsIgnoreCase(indexName)) {
                    return true;
                }
            }
        }
        return false;
    }
}
