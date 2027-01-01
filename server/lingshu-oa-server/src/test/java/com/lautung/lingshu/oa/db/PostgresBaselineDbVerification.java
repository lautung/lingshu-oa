package com.lautung.lingshu.oa.db;

import com.lautung.lingshu.oa.support.PostgresTestDatabase;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * db:verify 的真实数据库迁移验收（#639 T01）：PostgreSQL V1 基线 + Testcontainers 真实迁移 +
 * 同负载 MySQL 8.4 基线对照（全新临时容器，不触碰任何既有库/卷）。
 *
 * <p>类名刻意不以 Test 结尾（surefire 默认扫描不含本类）：常规 {@code mvn test} / {@code verify}
 * 仍只跑 H2 合同测试；db:verify（Maven -Dtest / Nx server:db-verify / make db-verify）显式运行。
 */
class PostgresBaselineDbVerification {

    private static final String MYSQL_IMAGE =
            "mysql:8.4@sha256:40cbe63f35f4ebcf8261d4bf3eceabce8a7d0043fef38b36315206a0c91a60ea";
    private static final String PG_MIGRATION_LOCATION = "classpath:db/pg-migration";
    private static final String MYSQL_MIGRATION_LOCATION = "classpath:db/migration";

    private static MySQLContainer mysqlContainer;

    @Test
    void postgresBaselineMatchesMysqlSeedBaseline() throws Exception {
        String pgDatabase = PostgresTestDatabase.createEmptyDatabase("pg_baseline");
        Flyway pgFlyway = PostgresTestDatabase.flyway(pgDatabase, PG_MIGRATION_LOCATION);
        MigrateResult pgResult = pgFlyway.migrate();
        assertEquals(1, pgResult.migrationsExecuted, "PG 空库应只执行 V1 基线");
        assertEquals("1", pgFlyway.info().current().getVersion().getVersion());

        MySQLContainer mysql = mysqlBaselineContainer();
        Flyway mysqlFlyway = Flyway.configure()
                .dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())
                .locations(MYSQL_MIGRATION_LOCATION)
                .load();
        MigrateResult mysqlResult = mysqlFlyway.migrate();
        assertTrue(mysqlResult.migrationsExecuted > 0, "MySQL 基线应真实执行现有迁移");
        assertEquals("179", mysqlFlyway.info().current().getVersion().getVersion(),
                "MySQL 基线应停在现有最终迁移 V179");

        Snapshot pg = snapshot(PostgresTestDatabase.connect(pgDatabase), false);
        Snapshot mysqlSnapshot = snapshot(
                java.sql.DriverManager.getConnection(
                        mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()), true);

        assertEquals(64, pg.tables().size(), "PG V1 应包含最终 64 张业务表");
        assertEquals(mysqlSnapshot.tables(), pg.tables(), "PG 业务表集合应与 MySQL 最终迁移一致");
        assertEquals(mysqlSnapshot.columns(), pg.columns(), "PG 列结构应与 MySQL 最终结构一致");
        assertEquals(mysqlSnapshot.counts(), pg.counts(), "PG 种子行数应与 MySQL 同负载基线一致");
        assertEquals(mysqlSnapshot.seedRows(), pg.seedRows(), "PG 种子关键行应与 MySQL 最终基线一致");

        try (Connection connection = PostgresTestDatabase.connect(pgDatabase)) {
            assertSeedExpectations(connection);
        }
    }

    @Test
    void postgresBaselineMigrationIsIdempotent() throws Exception {
        String database = PostgresTestDatabase.createEmptyDatabase("pg_idempotent");
        Flyway first = PostgresTestDatabase.flyway(database, PG_MIGRATION_LOCATION);
        assertEquals(1, first.migrate().migrationsExecuted, "空库首次迁移只执行 V1");

        Snapshot before = snapshot(PostgresTestDatabase.connect(database), false);
        Flyway second = PostgresTestDatabase.flyway(database, PG_MIGRATION_LOCATION);
        assertEquals(0, second.migrate().migrationsExecuted, "重复启动/重复 migrate 不应再执行 V1");
        assertEquals(1, queryLong(database, "SELECT COUNT(*) FROM flyway_schema_history"),
                "重复 migrate 不应写入新的迁移记录");
        Snapshot after = snapshot(PostgresTestDatabase.connect(database), false);
        assertEquals(before.counts(), after.counts(), "重复迁移后行数不应变化");
        assertEquals(before.seedRows(), after.seedRows(), "重复迁移后种子行不应变化");
    }

    @Test
    void postgresIdentitySequencesContinueAndSeedIdsStayExplicitInsertable() throws Exception {
        String database = PostgresTestDatabase.createEmptyDatabase("pg_sequence");
        PostgresTestDatabase.flyway(database, PG_MIGRATION_LOCATION).migrate();

        try (Connection connection = PostgresTestDatabase.connect(database)) {
            assertEquals(2, queryLong(connection, "SELECT COUNT(*) FROM sys_user"));
            assertEquals(2, queryLong(connection, "SELECT MAX(id) FROM sys_user"));
            connection.setAutoCommit(false);
            try {
                long autoId = insertReturningId(connection,
                        "INSERT INTO sys_user (username, name, status) VALUES ('seq_auto', '自动序列', 1)");
                assertEquals(3, autoId, "不带 id 的插入应接续种子最大 id（2 + 1）");
                assertTrue(autoId > 2);

                long explicitId = queryLong(connection,
                        "INSERT INTO sys_user (id, username, name, status) "
                                + "VALUES (981, 'seq_explicit', '显式 id', 1) RETURNING id");
                assertEquals(981, explicitId, "GENERATED BY DEFAULT 应允许显式 id（既有测试约定）");

                long nextAutoId = insertReturningId(connection,
                        "INSERT INTO sys_user (username, name, status) VALUES ('seq_after', '后续自增', 1)");
                assertTrue(nextAutoId > 2 && nextAutoId != explicitId,
                        "显式 id 插入后，后续自增仍应大于种子最大 id 且不与显式 id 冲突");

                long emptyTableId = insertReturningId(connection,
                        "INSERT INTO sys_dept (name, status) VALUES ('序列测试部门', 1)");
                assertEquals(1, emptyTableId, "空表 identity 应从 1 开始");

                long roomId = insertReturningId(connection,
                        "INSERT INTO meeting_room (name, capacity) VALUES ('序列测试会议室', 4)");
                assertEquals(1, roomId);
                assertEquals("序列测试会议室", queryString(connection,
                        "SELECT active_name FROM meeting_room WHERE id = " + roomId),
                        "生成列 active_name 应随未删行计算");

                long exceptionId = insertReturningId(connection,
                        "INSERT INTO oa_process_exception (phase, node_id, status) "
                                + "VALUES ('START', 'node-a', 'OPEN')");
                assertEquals(1, exceptionId);
                assertEquals("0:0:0:START:node-a", queryString(connection,
                        "SELECT open_key FROM oa_process_exception WHERE id = " + exceptionId),
                        "生成列 open_key 应按 MySQL 等价表达式计算");
            } finally {
                connection.rollback();
            }
        }
        assertEquals(2, queryLong(database, "SELECT COUNT(*) FROM sys_user"),
                "回滚后种子用户行数不变");
    }

    @Test
    void postgresDemoMigrationsExtendBaselineAndBridgeTemplateVersionLayer() throws Exception {
        String database = PostgresTestDatabase.createEmptyDatabase("pg_demo");
        Flyway flyway = PostgresTestDatabase.flyway(database, PG_MIGRATION_LOCATION,
                "classpath:db/pg-demo-migration");
        assertEquals(10, flyway.migrate().migrationsExecuted, "PG 演示路径应执行 V1 + 9 个演示迁移");
        assertEquals("159", flyway.info().current().getVersion().getVersion());

        try (Connection connection = PostgresTestDatabase.connect(database)) {
            assertEquals(5, queryLong(connection, "SELECT COUNT(*) FROM sys_user"));
            assertEquals(Set.of("admin", "alice", "bob", "carol", "user"),
                    queryStringSet(connection, "SELECT username FROM sys_user"));
            assertEquals(2, queryLong(connection, "SELECT COUNT(*) FROM oa_process_type"));
            assertEquals(9, queryLong(connection, "SELECT COUNT(*) FROM oa_process_template"));
            assertEquals(9, queryLong(connection, "SELECT COUNT(*) FROM oa_process_template_def"));
            assertEquals(9, queryLong(connection,
                    "SELECT COUNT(*) FROM oa_process_template WHERE template_id IS NOT NULL"));
            assertEquals(6, queryLong(connection, "SELECT COUNT(*) FROM oa_business_template"));
            assertEquals(6, queryLong(connection,
                    "SELECT COUNT(*) FROM oa_business_template b JOIN oa_process_template_def d "
                            + "ON d.id = b.process_template_id"));
            assertEquals(Set.of("BUSINESS", "GENERAL", "UNKNOWN"),
                    queryStringSet(connection, "SELECT DISTINCT purpose FROM oa_process_template_def"));
            assertEquals("GENERAL", queryString(connection,
                    "SELECT d.purpose FROM oa_process_template_def d "
                            + "JOIN oa_process_template t ON t.template_id = d.id "
                            + "WHERE t.process_definition_key = 'demoApproval'"));
            assertEquals(0, queryLong(connection,
                    "SELECT COUNT(*) FROM oa_process_template "
                            + "WHERE process_definition_key = 'demoApproval' AND status = 1"));
        }

        assertEquals(0, PostgresTestDatabase.flyway(database, PG_MIGRATION_LOCATION,
                "classpath:db/pg-demo-migration").migrate().migrationsExecuted,
                "重复启动不应重复执行演示迁移");
    }

    @Test
    void postgresRequiredExtensionsAreAvailable() throws Exception {
        String database = PostgresTestDatabase.createEmptyDatabase("pg_extensions");
        PostgresTestDatabase.flyway(database, PG_MIGRATION_LOCATION).migrate();

        try (Connection connection = PostgresTestDatabase.connect(database);
             Statement statement = connection.createStatement()) {
            Set<String> extensions = new TreeSet<>();
            try (ResultSet rs = statement.executeQuery(
                    "SELECT extname FROM pg_extension WHERE extname IN "
                            + "('vector', 'pg_trgm', 'pg_stat_statements')")) {
                while (rs.next()) {
                    extensions.add(rs.getString(1));
                }
            }
            assertEquals(Set.of("pg_stat_statements", "pg_trgm", "vector"), extensions,
                    "V1 应安装 vector / pg_trgm / pg_stat_statements 三个扩展");
            assertEquals("Asia/Shanghai", queryString(connection, "SHOW timezone"),
                    "PG 会话时区应与 ADR 0031 的 +08:00 口径同源");

            String preload;
            try (ResultSet rs = statement.executeQuery("SHOW shared_preload_libraries")) {
                assertTrue(rs.next());
                preload = rs.getString(1);
            }
            assertTrue(preload.contains("pg_stat_statements"),
                    "pg_stat_statements 需要 shared_preload_libraries 预加载，实际：" + preload);

            try (ResultSet rs = statement.executeQuery(
                    "SELECT '[1,2,3]'::vector <-> '[1,2,4]'::vector")) {
                assertTrue(rs.next());
                double distance = rs.getDouble(1);
                assertTrue(distance > 0.99 && distance < 1.01, "pgvector 距离运算应可用");
            }
            try (ResultSet rs = statement.executeQuery(
                    "SELECT similarity('lingshu-oa', 'lingshu')")) {
                assertTrue(rs.next());
                assertTrue(rs.getDouble(1) > 0.4, "pg_trgm similarity 应可用");
            }
            try (ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM pg_stat_statements")) {
                assertTrue(rs.next());
                assertTrue(rs.getLong(1) >= 0, "pg_stat_statements 视图应可查询");
            }
        }
    }

    private static MySQLContainer mysqlBaselineContainer() {
        if (mysqlContainer == null) {
            MySQLContainer started = new MySQLContainer(DockerImageName.parse(MYSQL_IMAGE).asCompatibleSubstituteFor("mysql"))
                    .withDatabaseName("lingshu_oa")
                    .withUsername("lingshu")
                    .withPassword("lingshu");
            started.start();
            mysqlContainer = started;
        }
        return mysqlContainer;
    }

    private static void assertSeedExpectations(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery(
                    "SELECT id, username, name, status FROM sys_user WHERE username = 'admin'")) {
                assertTrue(rs.next());
                assertEquals(1L, rs.getLong("id"));
                assertEquals("管理员", rs.getString("name"));
                assertEquals(1, rs.getInt("status"));
            }
            List<String> roles = new ArrayList<>();
            try (ResultSet rs = statement.executeQuery(
                    "SELECT role_code || ':' || data_scope FROM sys_role ORDER BY id")) {
                while (rs.next()) {
                    roles.add(rs.getString(1));
                }
            }
            assertEquals(List.of("config_admin:4", "super_admin:1", "finance:1"), roles);

            Map<String, Long> grantsByRole = new TreeMap<>();
            try (ResultSet rs = statement.executeQuery(
                    "SELECT r.role_code, COUNT(*) FROM sys_role_menu rm "
                            + "JOIN sys_role r ON r.id = rm.role_id AND r.is_deleted = 0 "
                            + "WHERE rm.is_deleted = 0 GROUP BY r.role_code")) {
                while (rs.next()) {
                    grantsByRole.put(rs.getString(1), rs.getLong(2));
                }
            }
            assertEquals(Map.of("config_admin", 11L, "super_admin", 123L, "finance", 5L),
                    grantsByRole, "菜单授予应按角色与基线一致");

            assertEquals(125, queryLong(connection, "SELECT COUNT(*) FROM sys_menu"));
            assertEquals(139, queryLong(connection, "SELECT COUNT(*) FROM sys_role_menu"));
            assertEquals(1, queryLong(connection,
                    "SELECT COUNT(*) FROM sys_user_role ur JOIN sys_user u ON u.id = ur.user_id "
                            + "JOIN sys_role r ON r.id = ur.role_id "
                            + "WHERE u.username = 'admin' AND r.role_code = 'super_admin'"));
            assertEquals(Set.of("expense_type", "hr_resign_reason", "sys_job_status",
                            "sys_login_status", "sys_notice_status", "sys_notice_type"),
                    queryStringSet(connection, "SELECT dict_type FROM sys_dict_type"));

            for (String menuPath : List.of("/system/sysUser", "/system/processSet/processType",
                    "/system/processMgr/exception", "/business")) {
                assertTrue(queryLong(connection,
                                "SELECT COUNT(*) FROM sys_menu WHERE path = '" + menuPath
                                        + "' AND is_deleted = 0") > 0,
                        "缺少种子菜单路径 " + menuPath);
            }
            for (String perm : List.of("system:user:add", "process:exception:reassign",
                    "kb:space:archive")) {
                assertTrue(queryLong(connection,
                                "SELECT COUNT(*) FROM sys_menu WHERE perms = '" + perm
                                        + "' AND is_deleted = 0") > 0,
                        "缺少种子按钮权限 " + perm);
            }

            assertEquals(22, queryLong(connection, "SELECT COUNT(*) FROM sys_dict_data"));
            assertEquals(2, queryLong(connection, "SELECT COUNT(*) FROM oa_process_template"));
            assertEquals("请假申请", queryString(connection,
                    "SELECT name FROM oa_process_template WHERE id = 1 AND status = 1"));
            assertEquals("未发布病假", queryString(connection,
                    "SELECT name FROM oa_process_template WHERE id = 2 AND status = 0"));
            assertEquals(2, queryLong(connection, "SELECT COUNT(*) FROM oa_process_template_def"));
            assertEquals(Set.of("UNKNOWN"), queryStringSet(connection,
                    "SELECT purpose FROM oa_process_template_def"));
            assertEquals(5, queryLong(connection, "SELECT COUNT(*) FROM attendance_leave_type"));
            assertEquals(1, queryLong(connection, "SELECT COUNT(*) FROM sys_config"));
        }
    }

    // ------------------------------------------------------------------
    // 快照对比：表集合、列定义（规范化类型）、行数、种子行（剔除时间列）
    // ------------------------------------------------------------------

    private record Snapshot(
            Set<String> tables,
            Map<String, List<String>> columns,
            Map<String, Long> counts,
            Map<String, List<List<String>>> seedRows) {
    }

    private static Snapshot snapshot(Connection connection, boolean mysql) throws SQLException {
        String schemaExpr = mysql ? "DATABASE()" : "current_schema()";
        Set<String> tables = new TreeSet<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT table_name FROM information_schema.tables "
                             + "WHERE table_type = 'BASE TABLE' AND table_schema = " + schemaExpr)) {
            while (rs.next()) {
                String name = rs.getString(1).toLowerCase(Locale.ROOT);
                if (isBusinessTable(name)) {
                    tables.add(name);
                }
            }
        }

        Map<String, List<String>> columns = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(mysql
                     ? "SELECT table_name, column_name, data_type, character_maximum_length, "
                             + "numeric_precision, numeric_scale, is_nullable, column_default, "
                             + "extra, generation_expression "
                             + "FROM information_schema.columns "
                             + "WHERE table_schema = DATABASE() "
                             + "ORDER BY table_name, ordinal_position"
                     : "SELECT table_name, column_name, data_type, character_maximum_length, "
                             + "numeric_precision, numeric_scale, is_nullable, column_default, "
                             + "is_identity, is_generated "
                             + "FROM information_schema.columns "
                             + "WHERE table_schema = current_schema() "
                             + "ORDER BY table_name, ordinal_position")) {
            while (rs.next()) {
                String table = rs.getString("table_name").toLowerCase(Locale.ROOT);
                if (!tables.contains(table)) {
                    continue;
                }
                String name = rs.getString("column_name").toLowerCase(Locale.ROOT);
                String type = canonicalType(rs.getString("data_type"), mysql);
                Long length = nullableLong(rs, "character_maximum_length");
                Long precision = nullableLong(rs, "numeric_precision");
                Long scale = nullableLong(rs, "numeric_scale");
                if (!"numeric".equals(type)) {
                    precision = null;
                    scale = null;
                }
                if (!Set.of("character varying", "character").contains(type)) {
                    length = null;
                }
                boolean nullable = "YES".equalsIgnoreCase(rs.getString("is_nullable"));
                String defaultValue = normalizeDefault(rs.getString("column_default"));
                boolean identity;
                boolean generated;
                if (mysql) {
                    String extra = rs.getString("extra");
                    identity = extra != null && extra.toLowerCase(Locale.ROOT).contains("auto_increment");
                    String normalizedExtra = extra == null ? "" : extra.toUpperCase(Locale.ROOT);
                    generated = normalizedExtra.contains("VIRTUAL GENERATED")
                            || normalizedExtra.contains("STORED GENERATED");
                } else {
                    identity = "YES".equalsIgnoreCase(rs.getString("is_identity"));
                    String generatedValue = rs.getString("is_generated");
                    generated = generatedValue != null && !"NEVER".equalsIgnoreCase(generatedValue);
                }
                String signature = name + "|" + type + "|" + length + "|" + precision + "|"
                        + scale + "|" + nullable + "|" + defaultValue + "|" + identity + "|"
                        + generated;
                columns.computeIfAbsent(table, ignored -> new ArrayList<>()).add(signature);
            }
        }

        Map<String, Long> counts = new TreeMap<>();
        Map<String, List<List<String>>> seedRows = new TreeMap<>();
        try (Statement statement = connection.createStatement()) {
            for (String table : tables) {
                long count;
                try (ResultSet rs = statement.executeQuery(
                        "SELECT COUNT(*) FROM " + quote(table, mysql))) {
                    assertTrue(rs.next());
                    count = rs.getLong(1);
                }
                counts.put(table, count);
                if (count == 0) {
                    continue;
                }
                List<List<String>> rows = new ArrayList<>();
                try (ResultSet rs = statement.executeQuery(
                        "SELECT * FROM " + quote(table, mysql) + " ORDER BY 1")) {
                    ResultSetMetaData metaData = rs.getMetaData();
                    List<String> columnNames = new ArrayList<>();
                    List<Integer> included = new ArrayList<>();
                    for (int index = 1; index <= metaData.getColumnCount(); index++) {
                        String columnName = metaData.getColumnLabel(index).toLowerCase(Locale.ROOT);
                        columnNames.add(columnName);
                        if (!columnName.equals("create_time") && !columnName.equals("update_time")) {
                            included.add(index);
                        }
                    }
                    rows.add(columnNames);
                    while (rs.next()) {
                        List<String> row = new ArrayList<>();
                        for (int index : included) {
                            row.add(normalizeValue(rs.getObject(index)));
                        }
                        rows.add(row);
                    }
                }
                seedRows.put(table, rows);
            }
        }
        return new Snapshot(tables, columns, counts, seedRows);
    }

    private static boolean isBusinessTable(String name) {
        return !name.equals("flyway_schema_history")
                && !name.startsWith("act_")
                && !name.startsWith("flw_");
    }

    private static String quote(String identifier, boolean mysql) {
        return mysql ? "`" + identifier.replace("`", "``") + "`"
                : "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private static String canonicalType(String dataType, boolean mysql) {
        String type = dataType.toLowerCase(Locale.ROOT);
        if (mysql) {
            return switch (type) {
                case "tinyint" -> "smallint";
                case "int" -> "integer";
                case "datetime", "timestamp" -> "timestamp";
                case "text", "mediumtext" -> "text";
                case "decimal" -> "numeric";
                case "varchar" -> "character varying";
                case "char" -> "character";
                default -> type;
            };
        }
        return switch (type) {
            case "timestamp without time zone" -> "timestamp";
            case "time without time zone" -> "time";
            default -> type;
        };
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static String normalizeDefault(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        normalized = normalized.replaceAll("::[a-zA-Z ]+$", "");
        while (normalized.startsWith("(") && normalized.endsWith(")")) {
            normalized = normalized.substring(1, normalized.length() - 1).trim();
        }
        if (normalized.equalsIgnoreCase("now()")
                || normalized.equalsIgnoreCase("current_timestamp")) {
            return "current_timestamp";
        }
        if (normalized.length() >= 2 && normalized.startsWith("'") && normalized.endsWith("'")) {
            return normalized.substring(1, normalized.length() - 1).replace("''", "'");
        }
        return normalized;
    }

    private static String normalizeValue(Object value) {
        if (value == null) {
            return "<null>";
        }
        if (value instanceof Number number) {
            try {
                return new BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
            } catch (NumberFormatException ignored) {
                return number.toString();
            }
        }
        return value.toString();
    }

    // ------------------------------------------------------------------
    // JDBC 小工具
    // ------------------------------------------------------------------

    private static long queryLong(String database, String sql) throws SQLException {
        try (Connection connection = PostgresTestDatabase.connect(database)) {
            return queryLong(connection, sql);
        }
    }

    private static long queryLong(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            assertTrue(rs.next(), "查询无结果: " + sql);
            return rs.getLong(1);
        }
    }

    private static String queryString(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            assertTrue(rs.next(), "查询无结果: " + sql);
            return rs.getString(1);
        }
    }

    private static Set<String> queryStringSet(Connection connection, String sql) throws SQLException {
        Set<String> values = new TreeSet<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    private static long insertReturningId(Connection connection, String sql) throws SQLException {
        String returningSql = sql.toUpperCase(Locale.ROOT).contains("RETURNING")
                ? sql : sql + " RETURNING id";
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(returningSql)) {
            assertTrue(rs.next(), "INSERT RETURNING 无结果: " + sql);
            return rs.getLong(1);
        }
    }
}
