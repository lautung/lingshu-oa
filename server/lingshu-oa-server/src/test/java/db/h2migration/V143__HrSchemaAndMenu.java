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
 * 人事底座（#376，ADR 0071）：五张人事表 + 索引 + 人事菜单（/business/hr 目录/三页/九按钮）
 * + {@code hr_resign_reason} 字典四项预置。
 *
 * <p>本票只落结构与种子，员工档案/合同/异动/调岗单/离职单的业务实现归后续票
 * （#377/#378/#379/#380）。建表用 {@code CREATE TABLE IF NOT EXISTS} 已是幂等；
 * MySQL 8 不支持 {@code CREATE INDEX IF NOT EXISTS}，索引先查元数据再建（与 V110/V130/V139
 * 同一纪律）。菜单/按钮/字典行是纯 DML，放 {@code db/seed/hr_menu_v143.sql}，
 * 全部由 {@code NOT EXISTS} 守住。
 */
public class V143__HrSchemaAndMenu extends BaseJavaMigration {

    private static final String SEED_RESOURCE = "db/seed/hr_menu_v143.sql";

    private static final String EMPLOYEE_TABLE = """
            CREATE TABLE IF NOT EXISTS hr_employee (
              id BIGINT NOT NULL AUTO_INCREMENT,
              employee_no VARCHAR(20) NOT NULL,
              user_id BIGINT DEFAULT NULL,
              name VARCHAR(20) NOT NULL,
              phone VARCHAR(20) NOT NULL,
              gender TINYINT NOT NULL DEFAULT 0,
              birthday DATE DEFAULT NULL,
              id_card VARCHAR(18) DEFAULT NULL,
              emergency_contact_name VARCHAR(20) DEFAULT NULL,
              emergency_contact_phone VARCHAR(20) DEFAULT NULL,
              dept_id BIGINT NOT NULL,
              post_id BIGINT NOT NULL,
              leader_id BIGINT DEFAULT NULL,
              hire_date DATE NOT NULL,
              leave_date DATE DEFAULT NULL,
              status TINYINT NOT NULL DEFAULT 1,
              remark VARCHAR(255) DEFAULT NULL,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    private static final String CONTRACT_TABLE = """
            CREATE TABLE IF NOT EXISTS hr_employee_contract (
              id BIGINT NOT NULL AUTO_INCREMENT,
              employee_id BIGINT NOT NULL,
              contract_type TINYINT NOT NULL,
              start_date DATE NOT NULL,
              end_date DATE DEFAULT NULL,
              signed_date DATE DEFAULT NULL,
              status TINYINT NOT NULL DEFAULT 1,
              remark VARCHAR(255) DEFAULT NULL,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    private static final String CHANGE_TABLE = """
            CREATE TABLE IF NOT EXISTS hr_employee_change (
              id BIGINT NOT NULL AUTO_INCREMENT,
              employee_id BIGINT NOT NULL,
              user_id BIGINT DEFAULT NULL,
              change_type TINYINT NOT NULL,
              old_dept_id BIGINT DEFAULT NULL,
              dept_id BIGINT NOT NULL,
              old_post_id BIGINT DEFAULT NULL,
              post_id BIGINT NOT NULL,
              effective_date DATE NOT NULL,
              business_type VARCHAR(64) DEFAULT NULL,
              business_id BIGINT DEFAULT NULL,
              operator_user_id BIGINT NOT NULL,
              reason VARCHAR(255) DEFAULT NULL,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    private static final String TRANSFER_TABLE = """
            CREATE TABLE IF NOT EXISTS hr_transfer (
              id BIGINT NOT NULL AUTO_INCREMENT,
              employee_id BIGINT NOT NULL,
              user_id BIGINT DEFAULT NULL,
              dept_id BIGINT NOT NULL,
              new_dept_id BIGINT NOT NULL,
              new_post_id BIGINT NOT NULL,
              effective_date DATE NOT NULL,
              reason VARCHAR(255) DEFAULT NULL,
              status TINYINT NOT NULL DEFAULT 0,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    private static final String RESIGN_TABLE = """
            CREATE TABLE IF NOT EXISTS hr_resign (
              id BIGINT NOT NULL AUTO_INCREMENT,
              employee_id BIGINT NOT NULL,
              user_id BIGINT DEFAULT NULL,
              dept_id BIGINT NOT NULL,
              leave_date DATE NOT NULL,
              reason_code VARCHAR(64) DEFAULT NULL,
              handover_note VARCHAR(500) DEFAULT NULL,
              status TINYINT NOT NULL DEFAULT 0,
              create_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              update_time DATETIME DEFAULT (CURRENT_TIMESTAMP),
              is_deleted TINYINT NOT NULL DEFAULT 0,
              PRIMARY KEY (id)
            )
            """;

    /** 索引名 → 建索引语句（表 ADR 0071 表结构草案，只加不改）。 */
    private static final String[][] INDEXES = {
            {"uk_hr_employee_no",
                    "CREATE UNIQUE INDEX uk_hr_employee_no ON hr_employee (employee_no)"},
            {"uk_hr_employee_user",
                    "CREATE UNIQUE INDEX uk_hr_employee_user ON hr_employee (user_id)"},
            {"uk_hr_employee_id_card",
                    "CREATE UNIQUE INDEX uk_hr_employee_id_card ON hr_employee (id_card)"},
            {"idx_hr_employee_dept_status",
                    "CREATE INDEX idx_hr_employee_dept_status ON hr_employee (dept_id, status)"},
            {"idx_hr_employee_leader",
                    "CREATE INDEX idx_hr_employee_leader ON hr_employee (leader_id)"},
            {"idx_hr_contract_employee_status",
                    "CREATE INDEX idx_hr_contract_employee_status "
                            + "ON hr_employee_contract (employee_id, status)"},
            {"idx_hr_contract_end_status",
                    "CREATE INDEX idx_hr_contract_end_status ON hr_employee_contract (end_date, status)"},
            {"idx_hr_change_employee_date",
                    "CREATE INDEX idx_hr_change_employee_date "
                            + "ON hr_employee_change (employee_id, effective_date)"},
            {"idx_hr_change_dept_type",
                    "CREATE INDEX idx_hr_change_dept_type ON hr_employee_change (dept_id, change_type)"},
            {"idx_hr_change_user",
                    "CREATE INDEX idx_hr_change_user ON hr_employee_change (user_id)"},
            {"idx_hr_change_business",
                    "CREATE INDEX idx_hr_change_business "
                            + "ON hr_employee_change (business_type, business_id)"},
            {"idx_hr_transfer_employee_status",
                    "CREATE INDEX idx_hr_transfer_employee_status ON hr_transfer (employee_id, status)"},
            {"idx_hr_transfer_dept_status",
                    "CREATE INDEX idx_hr_transfer_dept_status ON hr_transfer (dept_id, status)"},
            {"idx_hr_resign_employee_status",
                    "CREATE INDEX idx_hr_resign_employee_status ON hr_resign (employee_id, status)"},
            {"idx_hr_resign_dept_status",
                    "CREATE INDEX idx_hr_resign_dept_status ON hr_resign (dept_id, status)"},
    };

    private static final String[] TABLES = {
            "hr_employee", "hr_employee_contract", "hr_employee_change", "hr_transfer", "hr_resign"};

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        try (Statement statement = connection.createStatement()) {
            statement.execute(EMPLOYEE_TABLE);
            statement.execute(CONTRACT_TABLE);
            statement.execute(CHANGE_TABLE);
            statement.execute(TRANSFER_TABLE);
            statement.execute(RESIGN_TABLE);
        }
        for (String[] index : INDEXES) {
            if (!hasIndex(connection, index[0])) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(index[1]);
                }
            }
        }
        ScriptUtils.executeSqlScript(connection, new ClassPathResource(SEED_RESOURCE));
    }

    /**
     * H2 的索引在元数据里挂在表上，MySQL 挂在 catalog 上；按索引名在五张表上各找一遍即可
     * （索引名全库唯一，与 V139 同一写法）。
     */
    private boolean hasIndex(Connection connection, String indexName) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        for (String table : TABLES) {
            try (ResultSet indexes = metaData.getIndexInfo(
                    connection.getCatalog(), null, table, false, false)) {
                while (indexes.next()) {
                    String name = indexes.getString("INDEX_NAME");
                    if (name != null && name.equalsIgnoreCase(indexName)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
