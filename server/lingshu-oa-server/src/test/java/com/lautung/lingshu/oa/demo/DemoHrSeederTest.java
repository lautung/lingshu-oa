package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.demo.mapper.DemoHrMapper;
import com.lautung.lingshu.oa.demo.repository.DemoHrRepository;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.hr.HrEmployeeContract;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 人事演示种子的启动重锚合同（#407）：V144 的相对日期只在建卷时执行一次，卷存活到第 16 / 21 天
 * 后「待入职」与「30 天内到期」双双消失，J3 转红。
 *
 * <p>用例先把种子行整体前移模拟「旧卷」（重锚前派生状态为 0，复现缺陷），再由
 * {@link DemoHrSeeder#seed()} 按 {@code CURRENT_DATE} 重锚，断言派生口径恢复：待入职一条、
 * 30 天内到期合同一条，且合同仍是一年期形状。
 *
 * <p>每个用例一份独立内存库：删除种子行那条用例会清空人事表，共库会污染其余用例。
 */
class DemoHrSeederTest {

    private static final String CONTRACT_REMARK = "演示合同（30 天内到期）";

    @Test
    void reseedingReanchorsPendingOnboardAndExpiringContractOnAStaleVolume() throws SQLException {
        String url = migrate("stale_volume");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            // 模拟卷存活 20 天：种子的 +15 天入职、+20 天到期都已落进过去。
            statement.executeUpdate("UPDATE hr_employee SET hire_date = CURRENT_DATE - INTERVAL '5' DAY "
                    + "WHERE employee_no = 'EMP0004'");
            statement.executeUpdate("UPDATE hr_employee_contract "
                    + "SET start_date = CURRENT_DATE - INTERVAL '365' DAY, "
                    + "end_date = CURRENT_DATE - INTERVAL '5' DAY WHERE remark = '" + CONTRACT_REMARK + "'");
            assertEquals(0, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee WHERE employee_no = 'EMP0004' "
                            + "AND status = 1 AND hire_date > CURRENT_DATE AND is_deleted = 0")),
                    "重锚前「待入职」应已漂出派生口径（复现 J3 红）");
            assertEquals(0, expiringContractCount(statement),
                    "重锚前「30 天内到期」应已漂出派生口径（复现 J3 红）");

            seed(url);

            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee WHERE employee_no = 'EMP0004' "
                            + "AND status = 1 AND hire_date = CURRENT_DATE + INTERVAL '15' DAY "
                            + "AND is_deleted = 0")), "重锚后待入职档案回到今天 +15 天");
            assertEquals(1, expiringContractCount(statement), "重锚后到期合同回到 30 天窗口内");
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee_contract WHERE remark = '" + CONTRACT_REMARK + "' "
                            + "AND end_date = CURRENT_DATE + INTERVAL '20' DAY "
                            + "AND start_date = CURRENT_DATE - INTERVAL '345' DAY "
                            + "AND signed_date = CURRENT_DATE - INTERVAL '345' DAY "
                            + "AND is_deleted = 0")), "合同仍是一年期形状（开始/签署 345 天前、到期 20 天后）");
        }
    }

    @Test
    void reseedingIsIdempotentAndTouchesOnlySeedRows() throws SQLException {
        String url = migrate("idempotent");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            // 非种子行（测试自建档案）的入职日期不得被重锚动到。
            statement.executeUpdate("INSERT INTO hr_employee (employee_no, user_id, name, phone, gender, "
                    + "dept_id, post_id, hire_date, status, remark, is_deleted) SELECT 'EMP7777', NULL, "
                    + "'真实档案', '13800007777', 0, e.dept_id, e.post_id, CURRENT_DATE - INTERVAL '400' DAY, "
                    + "1, '非种子档案', 0 FROM hr_employee e WHERE e.employee_no = 'EMP0004'");

            seed(url);
            seed(url);

            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee WHERE employee_no = 'EMP0004' AND is_deleted = 0")),
                    "重锚不得新增或软删种子档案");
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee_contract WHERE remark = '" + CONTRACT_REMARK + "' "
                            + "AND is_deleted = 0")), "重锚不得新增种子合同");
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee WHERE employee_no = 'EMP7777' "
                            + "AND hire_date = CURRENT_DATE - INTERVAL '400' DAY")),
                    "非种子档案的入职日期不得被重锚改写");
        }
    }

    @Test
    void reseedingLeavesANonSeedContractWithTheSameRemarkAlone() throws SQLException {
        String url = migrate("same_remark_contract");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            // 备注是用户可写的自由文本：别的档案上恰好同名备注的合同不是演示种子，日期不得被搬走。
            statement.executeUpdate("INSERT INTO hr_employee_contract (employee_id, contract_type, "
                    + "start_date, end_date, signed_date, status, remark, is_deleted) SELECT e.id, 1, "
                    + "CURRENT_DATE - INTERVAL '700' DAY, CURRENT_DATE - INTERVAL '340' DAY, "
                    + "CURRENT_DATE - INTERVAL '700' DAY, 1, '" + CONTRACT_REMARK + "', 0 "
                    + "FROM hr_employee e WHERE e.employee_no = 'EMP0002'");

            seed(url);

            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee_contract c JOIN hr_employee e ON e.id = c.employee_id "
                            + "WHERE e.employee_no = 'EMP0002' AND c.remark = '" + CONTRACT_REMARK + "' "
                            + "AND c.end_date = CURRENT_DATE - INTERVAL '340' DAY")),
                    "非种子档案上的同名备注合同保持原日期");
        }
    }

    @Test
    void reseedingLeavesTerminatedContractsAlone() throws SQLException {
        String url = migrate("terminated");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            // 演示里把这份合同终止过（status = 3）：历史日期不该被重锚搬回今天。
            statement.executeUpdate("UPDATE hr_employee_contract SET status = 3, "
                    + "start_date = CURRENT_DATE - INTERVAL '400' DAY, "
                    + "end_date = CURRENT_DATE - INTERVAL '40' DAY WHERE remark = '" + CONTRACT_REMARK + "'");

            seed(url);

            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee_contract WHERE remark = '" + CONTRACT_REMARK + "' "
                            + "AND status = 3 AND end_date = CURRENT_DATE - INTERVAL '40' DAY")),
                    "已终止的演示合同保持原日期");
        }
    }

    /**
     * 三条在职档案：入职日是「当年 1 月 5 日」，在 1 月 1–4 日建卷时会比今天大 1–4 天，
     * 派生状态算成「待入职」，员工页的「在职」计数少 3（#411）。
     *
     * <p>断言用的 {@code hire_date <= CURRENT_DATE} 是 {@code HrEmployeeMapper.xml} 里
     * 「在职/待入职」派生式的同形拷贝（{@code selectEmployeeStats} 的 onboard 子查询）。
     * 改那边口径时这里要跟着改——本包的 seeder 测试都直接对 H2 断言，不起 Spring 切片。
     */
    @Test
    void reseedingPullsFutureDatedInServiceArchivesBackToToday() throws SQLException {
        String url = migrate("future_dated_onboard");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            // 模拟「1 月 3 日建卷」：V144 的 CAST(CONCAT(YEAR(CURRENT_DATE), '-01-05') AS DATE)
            // 比今天大两天，三条在职档案全部派生为「待入职」，stats.onboard 少 3（#411）。
            statement.executeUpdate("UPDATE hr_employee SET hire_date = CURRENT_DATE + INTERVAL '2' DAY "
                    + "WHERE employee_no IN ('EMP0001', 'EMP0002', 'EMP0003')");
            assertEquals(0, onServiceCount(statement),
                    "重锚前三条在职档案应已派生为待入职（复现 J3 的 onboard 红）");

            seed(url);

            assertEquals(3, onServiceCount(statement), "重锚后三条在职档案回到「入职日不晚于今天」");
        }
    }

    @Test
    void reseedingLeavesResignedOrDeletedInServiceArchivesAlone() throws SQLException {
        String url = migrate("resigned_onboard");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            // 离职的种子行（status = 0）与软删行不该被「拉回今天」：那会把它改回在职语义。
            statement.executeUpdate("UPDATE hr_employee SET hire_date = CURRENT_DATE + INTERVAL '2' DAY, "
                    + "status = 0 WHERE employee_no = 'EMP0001'");
            statement.executeUpdate("UPDATE hr_employee SET hire_date = CURRENT_DATE + INTERVAL '2' DAY, "
                    + "is_deleted = 1 WHERE employee_no = 'EMP0002'");
            // EMP0003 保持健康的未来入职，用来证明守卫只放过该修的那条。
            statement.executeUpdate("UPDATE hr_employee SET hire_date = CURRENT_DATE + INTERVAL '2' DAY "
                    + "WHERE employee_no = 'EMP0003'");

            seed(url);

            assertEquals(1, onServiceCount(statement), "只有健康的那条被拉回今天，离职/软删两条不动");
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee WHERE employee_no = 'EMP0001' "
                            + "AND status = 0 AND hire_date = CURRENT_DATE + INTERVAL '2' DAY")),
                    "已离职档案的日期与状态都保持原样");
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee WHERE employee_no = 'EMP0002' "
                            + "AND is_deleted = 1 AND hire_date = CURRENT_DATE + INTERVAL '2' DAY")),
                    "软删档案的日期保持原样");
        }
    }

    @Test
    void reseedingKeepsPastDatedInServiceHireDates() throws SQLException {
        String url = migrate("past_dated_onboard");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            // 正常日期建卷（不是 1 月 1–4 日）：当年 1 月 5 日已是过去，入职日必须原样保留，
            // 不能被「重锚到今天」抹平成今天。
            statement.executeUpdate("UPDATE hr_employee SET hire_date = CURRENT_DATE - INTERVAL '100' DAY "
                    + "WHERE employee_no = 'EMP0001'");
            LocalDate before = dateOf(statement, "EMP0001");
            assertNotNull(before);

            seed(url);

            assertEquals(before, dateOf(statement, "EMP0001"), "过去日期的入职日不得被重锚改写");
        }
    }

    @Test
    void reseedingSkipsSilentlyWhenSeedRowsAreAbsent() {
        String url = migrate("absent_rows");
        JdbcTemplate jdbc = jdbc(url);
        jdbc.update("DELETE FROM hr_employee_contract");
        jdbc.update("DELETE FROM hr_employee");

        // 种子行被删（演示 UI 里删过档案/合同）时只记日志，不抛异常拖垮启动。
        seed(url);
    }

    /**
     * 三条演示档案里「算在职」的行数，谓词照抄 {@code HrEmployeeMapper.xml} 的
     * {@code selectEmployeeStats} onboard 子查询（{@code is_deleted = 0 and status = 1
     * and hire_date <= today}）。改那边口径时这里要跟着改——本包的 seeder 测试都直接对 H2
     * 断言，不起 Spring 切片。
     */
    private static int onServiceCount(Statement statement) throws SQLException {
        return intValue(statement.executeQuery(
                "SELECT COUNT(*) FROM hr_employee WHERE employee_no IN ('EMP0001', 'EMP0002', 'EMP0003') "
                        + "AND status = " + HrEmployee.STATUS_ACTIVE
                        + " AND hire_date <= CURRENT_DATE AND is_deleted = 0"));
    }

    private static LocalDate dateOf(Statement statement, String employeeNo) throws SQLException {
        try (ResultSet result = statement.executeQuery(
                "SELECT hire_date FROM hr_employee WHERE employee_no = '" + employeeNo + "'")) {
            result.next();
            return result.getObject(1, LocalDate.class);
        }
    }

    /** 30 天内到期合同的派生口径（与 HrEmployeeMapper 的员工页统计同式，窗口取同一常量）。 */
    private static int expiringContractCount(Statement statement) throws SQLException {
        return intValue(statement.executeQuery(
                "SELECT COUNT(*) FROM hr_employee_contract c WHERE c.remark = '" + CONTRACT_REMARK + "' "
                        + "AND c.is_deleted = 0 AND c.status = " + HrEmployeeContract.STATUS_ACTIVE
                        + " AND c.end_date >= CURRENT_DATE AND c.end_date <= CURRENT_DATE "
                        + "+ INTERVAL '" + HrEmployeeContract.EXPIRING_DAYS + "' DAY"));
    }

    private static int intValue(ResultSet result) throws SQLException {
        result.next();
        return result.getInt(1);
    }

    private static JdbcTemplate jdbc(String url) {
        return new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
    }

    /** 在独立 H2 库上装配真实 MyBatis Mapper/Repository 驱动 seeder，夹具继续用 JdbcTemplate。 */
    private static void seed(String url) {
        try (SqlSession session = openSession(url)) {
            DemoHrMapper mapper = session.getMapper(DemoHrMapper.class);
            new DemoHrSeeder(new DemoHrRepository(mapper)).seed();
        }
    }

    private static SqlSession openSession(String url) {
        Configuration configuration = new Configuration();
        String resource = "com/lautung/lingshu/oa/demo/mapper/xml/DemoHrMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments())
                    .parse();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        configuration.setEnvironment(new Environment("demo-hr-seeder-test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource("org.h2.Driver", url, "sa", "")));
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        return factory.openSession(true);
    }

    /** 建一份独立内存库并跑完全部迁移（含 demo 种子），返回 JDBC URL。 */
    private static String migrate(String suffix) {
        String url = "jdbc:h2:mem:lingshu_oa_demo_hr_seeder_" + suffix + ";DB_CLOSE_DELAY=-1;"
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
