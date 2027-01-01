package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.demo.mapper.DemoExpenseMapper;
import com.lautung.lingshu.oa.demo.repository.DemoExpenseRepository;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link DemoExpenseSeeder} 合同（#489）：每月 1 日、跨年元旦与长期存活卷场景下，
 * 演示报销单的时间与明细/发票日期动态锚定到当前月份与当年（且不晚于当天），
 * 仅作用于未删种子行，不触碰草稿空字段与非种子单据。
 */
class DemoExpenseSeederTest {

    @Test
    void reanchorsDemoExpenseDatesIntoCurrentMonthWhenTodayIsFirstOfMonth() throws SQLException {
        String url = migrate("first_of_month");
        LocalDate april30 = LocalDate.of(2026, 4, 30);
        LocalDate may1 = LocalDate.of(2026, 5, 1);

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            shiftAllSeedDates(statement, april30);

            seed(url, may1);

            assertEquals(4, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim_item WHERE expense_date = DATE '2026-05-01' "
                            + "AND is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_invoice WHERE invoice_no = 'DEMO-INV-001' "
                            + "AND invoice_date = DATE '2026-05-01' AND is_deleted = 0")));
            assertEquals(LocalDateTime.of(2026, 5, 1, 12, 0),
                    timestampOf(statement, "演示：差旅费报销（已通过待付款）", "submit_time"));
            assertEquals(LocalDateTime.of(2026, 5, 1, 12, 0),
                    timestampOf(statement, "演示：差旅费报销（已通过待付款）", "finish_time"));
            assertNull(timestampOf(statement, "演示：差旅费报销（已通过待付款）", "paid_time"));
            assertNull(timestampOf(statement, "演示：办公用品报销（审批中）", "finish_time"));
            assertEquals(LocalDateTime.of(2026, 5, 1, 12, 0),
                    timestampOf(statement, "演示：通讯费报销（已付款）", "paid_time"));
            assertNull(timestampOf(statement, "演示：草稿报销（未提交）", "submit_time"));
        }
    }

    @Test
    void reanchorsDemoExpenseDatesOnJanFirstAcrossYearBoundary() throws SQLException {
        String url = migrate("jan_first");
        LocalDate dec31 = LocalDate.of(2025, 12, 31);
        LocalDate jan1 = LocalDate.of(2026, 1, 1);

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            shiftAllSeedDates(statement, dec31);

            seed(url, jan1);

            assertEquals(4, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim_item WHERE expense_date = DATE '2026-01-01' "
                            + "AND is_deleted = 0")));
            assertEquals(LocalDateTime.of(2026, 1, 1, 12, 0),
                    timestampOf(statement, "演示：通讯费报销（已付款）", "finish_time"));
        }
    }

    @Test
    void usesYesterdayWhenTodayIsNotFirstOfMonth() throws SQLException {
        String url = migrate("mid_month");
        LocalDate stale = LocalDate.of(2025, 6, 10);
        LocalDate may15 = LocalDate.of(2026, 5, 15);

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            shiftAllSeedDates(statement, stale);

            seed(url, may15);

            assertEquals(4, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim_item WHERE expense_date = DATE '2026-05-14' "
                            + "AND is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_invoice WHERE invoice_no = 'DEMO-INV-001' "
                            + "AND invoice_date = DATE '2026-05-14' AND is_deleted = 0")));
        }
    }

    @Test
    void isIdempotentAndLeavesNonSeedAndDeletedClaimsUntouched() throws SQLException {
        String url = migrate("idempotent_isolation");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            // 非种子单据与已软删种子单据都必须保留原日期。
            statement.executeUpdate("""
                    INSERT INTO expense_claim (applicant_id, dept_id, reason, total_amount, status,
                                               submit_time, finish_time, pay_status, is_deleted)
                    SELECT u.id, u.dept_id, '自建非种子报销', 99.00, 2,
                           TIMESTAMP '2025-03-01 09:00:00', TIMESTAMP '2025-03-01 10:00:00', 0, 0
                    FROM sys_user u WHERE u.username = 'alice'
                    """);
            statement.executeUpdate("""
                    INSERT INTO expense_claim_item (claim_id, expense_date, expense_type, amount,
                                                    description, sort_no, is_deleted)
                    SELECT id, DATE '2025-03-01', '1', 99.00, '自建明细', 0, 0
                    FROM expense_claim WHERE reason = '自建非种子报销'
                    """);
            statement.executeUpdate("""
                    UPDATE expense_claim SET is_deleted = 1,
                           submit_time = TIMESTAMP '2025-03-01 09:00:00'
                    WHERE reason = '演示：办公用品报销（审批中）'
                    """);
            statement.executeUpdate("""
                    UPDATE expense_claim_item SET expense_date = DATE '2025-03-01'
                    WHERE claim_id IN (SELECT id FROM expense_claim WHERE reason = '演示：办公用品报销（审批中）')
                    """);

            seed(url, LocalDate.of(2026, 5, 1));
            seed(url, LocalDate.of(2026, 5, 1));

            assertEquals(4, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim WHERE reason LIKE '演示：%'")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim_item WHERE description = '自建明细' "
                            + "AND expense_date = DATE '2025-03-01'")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim WHERE reason = '演示：办公用品报销（审批中）' "
                            + "AND is_deleted = 1 AND submit_time = TIMESTAMP '2025-03-01 09:00:00'")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim_item i JOIN expense_claim c ON c.id = i.claim_id "
                            + "WHERE c.reason = '演示：办公用品报销（审批中）' AND i.expense_date = DATE '2025-03-01'")));
        }
    }

    private static void shiftAllSeedDates(Statement statement, LocalDate targetDate) throws SQLException {
        String dateLiteral = "DATE '" + targetDate + "'";
        String tsLiteral = "TIMESTAMP '" + targetDate.atTime(10, 0) + ":00'";
        statement.executeUpdate("UPDATE expense_claim_item SET expense_date = " + dateLiteral);
        statement.executeUpdate("UPDATE expense_invoice SET invoice_date = " + dateLiteral);
        statement.executeUpdate("UPDATE expense_claim SET "
                + "submit_time = CASE WHEN submit_time IS NOT NULL THEN " + tsLiteral + " ELSE NULL END, "
                + "finish_time = CASE WHEN finish_time IS NOT NULL THEN " + tsLiteral + " ELSE NULL END, "
                + "paid_time = CASE WHEN paid_time IS NOT NULL THEN " + tsLiteral + " ELSE NULL END");
    }

    private static LocalDateTime timestampOf(Statement statement, String reason, String column)
            throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "SELECT " + column + " FROM expense_claim WHERE reason = '" + reason + "'")) {
            rs.next();
            Timestamp ts = rs.getTimestamp(1);
            return ts == null ? null : ts.toLocalDateTime();
        }
    }

    private static int intValue(ResultSet result) throws SQLException {
        result.next();
        return result.getInt(1);
    }

    private static void seed(String url, LocalDate today) {
        try (SqlSession session = openSession(url)) {
            DemoExpenseMapper mapper = session.getMapper(DemoExpenseMapper.class);
            new DemoExpenseSeeder(new DemoExpenseRepository(mapper)).seed(today);
        }
    }

    private static SqlSession openSession(String url) {
        Configuration configuration = new Configuration();
        String resource = "com/lautung/lingshu/oa/demo/mapper/xml/DemoExpenseMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments())
                    .parse();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        configuration.setEnvironment(new Environment("demo-expense-seeder-test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource("org.h2.Driver", url, "sa", "")));
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        return factory.openSession(true);
    }

    private static String migrate(String suffix) {
        String url = "jdbc:h2:mem:lingshu_oa_demo_expense_seeder_" + suffix + ";DB_CLOSE_DELAY=-1;"
                + "DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;"
                + "INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP";
        Flyway.configure()
                .dataSource(url, "sa", "")
                .locations("classpath:db/h2migration", "classpath:db/h2demomigration")
                .load()
                .migrate();
        return url;
    }
}
