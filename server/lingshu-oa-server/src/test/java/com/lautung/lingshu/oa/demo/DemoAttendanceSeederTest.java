package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.demo.mapper.DemoAttendanceMapper;
import com.lautung.lingshu.oa.demo.repository.DemoAttendanceRepository;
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
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link DemoAttendanceSeeder} 合同（#489）：跨年启动时自动补齐当年的演示节假日
 * （7 个休假日 + 2 个补班日），且不覆盖已有/人工调整过的日期，重复启动幂等。
 */
class DemoAttendanceSeederTest {

    @Test
    void seedsCurrentYearHolidaysWhenVolumeCrossesIntoNewYear() throws SQLException {
        String url = migrate("cross_year");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            assertEquals(0, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE YEAR(holiday_date) = 2028")));

            seed(url, LocalDate.of(2028, 1, 1));

            assertEquals(9, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE YEAR(holiday_date) = 2028")));
            assertEquals(7, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE YEAR(holiday_date) = 2028 AND day_type = 1")));
            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE YEAR(holiday_date) = 2028 AND day_type = 2")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE holiday_date = DATE '2028-01-01' "
                            + "AND name = '元旦' AND day_type = 1")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE holiday_date = DATE '2028-02-15' "
                            + "AND name = '春节调休补班' AND day_type = 2")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE holiday_date = DATE '2028-10-10' "
                            + "AND name = '国庆调休补班' AND day_type = 2")));
            assertEquals(9, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE YEAR(holiday_date) = 2028 "
                            + "AND create_time IS NOT NULL AND update_time IS NOT NULL")));
        }
    }

    @Test
    void isIdempotentAndPreservesExistingCustomizedHolidays() throws SQLException {
        String url = migrate("idempotent_preserve");

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(
                    "INSERT INTO attendance_holiday (holiday_date, name, day_type) "
                            + "VALUES (DATE '2029-01-01', '自定义元旦', 2)");

            seed(url, LocalDate.of(2029, 1, 1));
            seed(url, LocalDate.of(2029, 6, 1));

            assertEquals(9, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE YEAR(holiday_date) = 2029")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE holiday_date = DATE '2029-01-01' "
                            + "AND name = '自定义元旦' AND day_type = 2")));
        }
    }

    private static int intValue(ResultSet result) throws SQLException {
        result.next();
        return result.getInt(1);
    }

    private static void seed(String url, LocalDate today) {
        try (SqlSession session = openSession(url)) {
            DemoAttendanceMapper mapper = session.getMapper(DemoAttendanceMapper.class);
            new DemoAttendanceSeeder(new DemoAttendanceRepository(mapper)).seed(today);
        }
    }

    private static SqlSession openSession(String url) {
        Configuration configuration = new Configuration();
        String resource = "com/lautung/lingshu/oa/demo/mapper/xml/DemoAttendanceMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments())
                    .parse();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        configuration.setEnvironment(new Environment("demo-attendance-seeder-test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource("org.h2.Driver", url, "sa", "")));
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        return factory.openSession(true);
    }

    private static String migrate(String suffix) {
        String url = "jdbc:h2:mem:lingshu_oa_demo_attendance_seeder_" + suffix + ";DB_CLOSE_DELAY=-1;"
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
