package com.lautung.lingshu.oa.demo;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DemoMigrationContractTest {

    private static final String URL = "jdbc:h2:mem:lingshu_oa_demo_migration;DB_CLOSE_DELAY=-1;"
            + "DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;"
            + "INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP";

    private static final String ATTENDANCE_SEED = "db/h2demomigration/V141__demo_attendance_seed.sql";

    private static final String HR_SEED = "db/h2demomigration/V144__demo_hr_seed.sql";

    private static final String EXPENSE_SEED = "db/h2demomigration/V146__demo_expense_seed.sql";

    private static final String SCHEDULE_SEED = "db/h2demomigration/V148__demo_schedule_seed.sql";

    private static final String KB_SEED = "db/h2demomigration/V150__demo_kb_seed.sql";

    @Test
    void demoMigrationsSeedTheApprovalTemplateUnpublishedAndLeavePublishingToTheSeeder() throws SQLException {
        migrate();

        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement()) {
            assertEquals(0, intValue(statement.executeQuery(
                    "SELECT status FROM oa_process_template WHERE process_definition_key = 'demoApproval' "
                            + "AND is_deleted = 0")));
            assertEquals(0, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_template_publication")));
            assertEquals(3, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_user WHERE username IN ('alice', 'bob', 'carol') AND is_deleted = 0")));
            assertTrue(intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_cc_rule r JOIN sys_user u ON u.id = r.user_id "
                            + "WHERE r.process_definition_key = 'demoApproval' AND u.username = 'carol' "
                            + "AND r.is_deleted = 0")) > 0);
        }
    }

    @Test
    void demoAttendanceSeedIsCompleteAndReplaySafe() throws SQLException {
        migrate();

        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement()) {
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_dept WHERE name = '演示部门' AND parent_id = 0 "
                            + "AND ancestors = CONCAT(',0,', id, ',') AND is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_dept d JOIN sys_user bob ON bob.username = 'bob' "
                            + "WHERE d.name = '演示部门' AND d.leader_user_id = bob.id AND d.is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_user u JOIN sys_dept d ON d.id = u.dept_id "
                            + "WHERE u.username = 'alice' AND d.name = '演示部门' AND u.is_deleted = 0")));

            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_shift WHERE name = '演示班次' "
                            + "AND start_time = '09:00:00' AND end_time = '18:00:00' "
                            + "AND lunch_start = '12:00:00' AND lunch_end = '13:00:00' "
                            + "AND is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_group WHERE name = '演示考勤组' "
                            + "AND workdays = '1,2,3,4,5' AND is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_group_member m "
                            + "JOIN attendance_group g ON g.id = m.group_id "
                            + "JOIN sys_user u ON u.id = m.user_id "
                            + "WHERE g.name = '演示考勤组' AND u.username = 'alice'")));

            assertTrue(intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE day_type = 1 "
                            + "AND YEAR(holiday_date) = YEAR(CURRENT_DATE)")) >= 2);
            assertTrue(intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_holiday WHERE day_type = 2 "
                            + "AND YEAR(holiday_date) = YEAR(CURRENT_DATE)")) >= 1);

            assertTrue(intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM attendance_leave_ledger l "
                            + "JOIN sys_user u ON u.id = l.user_id "
                            + "JOIN attendance_leave_type t ON t.id = l.leave_type_id "
                            + "WHERE u.username = 'alice' AND t.name = '年假' AND l.entry_type = 1 "
                            + "AND l.change_hours = 40.00 AND l.is_deleted = 0")) >= 1);

            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_template WHERE process_definition_key IN "
                            + "('attendanceLeave', 'attendanceOvertime') AND status = 0 AND is_deleted = 0")));
            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_approver_rule r "
                            + "JOIN oa_process_template p ON p.id = r.process_template_id "
                            + "WHERE p.process_definition_key IN ('attendanceLeave', 'attendanceOvertime') "
                            + "AND r.task_definition_key = 'deptLeaderReview' "
                            + "AND r.source_type = 'DEPT_LEADER' AND r.is_deleted = 0")));
            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_business_template b "
                            + "JOIN oa_process_template p ON p.template_id = b.process_template_id "
                            + "WHERE b.business_type IN ('attendance.leave', 'attendance.overtime') "
                            + "AND p.process_definition_key IN ('attendanceLeave', 'attendanceOvertime') "
                            + "AND b.is_deleted = 0")));

            int[] before = seedCounts(statement);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(ATTENDANCE_SEED));
            int[] after = seedCounts(statement);
            assertEquals(before[0], after[0], "重放不得新增部门/账号归属");
            assertEquals(before[1], after[1], "重放不得新增班次/考勤组/成员");
            assertEquals(before[2], after[2], "重放不得新增节假日");
            assertEquals(before[3], after[3], "重放不得新增发放流水");
            assertEquals(before[4], after[4], "重放不得新增模板/规则/映射");
        }
    }

    @Test
    void demoHrSeedIsCompleteAndReplaySafe() throws SQLException {
        migrate();

        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement()) {
            // 演示岗位：档案的 post_id 是 NOT NULL 单值主岗位。
            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_post WHERE post_code IN ('demo-specialist', 'demo-manager') "
                            + "AND status = 1 AND is_deleted = 0")));

            // 三条在职档案对齐演示部门与各自单值主岗位；原始迁移把入职日写成当年 1 月 5 日，
            // 1 月 1–4 日会晚于 CURRENT_DATE（运行时由 DemoHrSeeder 重锚，见 DemoHrSeederTest，#633）。
            assertEquals(3, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee e JOIN sys_dept d ON d.id = e.dept_id "
                            + "WHERE e.employee_no IN ('EMP0001', 'EMP0002', 'EMP0003') "
                            + "AND d.name = '演示部门' AND e.status = 1 "
                            + "AND e.hire_date = CAST(CONCAT(YEAR(CURRENT_DATE), '-01-05') AS DATE) "
                            + "AND e.is_deleted = 0")));
            // 每条档案都挂且只挂一个主岗位：alice/carol 演示专员、bob 演示主管。
            assertEquals(3, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee e WHERE e.employee_no IN "
                            + "('EMP0001', 'EMP0002', 'EMP0003') AND e.post_id IS NOT NULL "
                            + "AND e.is_deleted = 0")));
            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(DISTINCT e.post_id) FROM hr_employee e "
                            + "WHERE e.employee_no IN ('EMP0001', 'EMP0002', 'EMP0003') "
                            + "AND e.is_deleted = 0")));

            // 待入职：无账号、入职日期在未来。
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee e WHERE e.employee_no = 'EMP0004' "
                            + "AND e.user_id IS NULL AND e.status = 1 AND e.hire_date > CURRENT_DATE "
                            + "AND e.is_deleted = 0")));

            // 30 天内到期合同：生效、结束日期落在今天与今天+30 天之间。
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM hr_employee_contract c JOIN hr_employee e ON e.id = c.employee_id "
                            + "WHERE e.employee_no = 'EMP0001' AND c.status = 1 AND c.is_deleted = 0 "
                            + "AND c.end_date >= CURRENT_DATE "
                            + "AND c.end_date <= CURRENT_DATE + INTERVAL '30' DAY")));

            // admin 划入演示部门（DEPT_LEADER 按发起人部门解析）。
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_user u JOIN sys_dept d ON d.id = u.dept_id "
                            + "WHERE u.username = 'admin' AND d.name = '演示部门' AND u.is_deleted = 0")));

            // 两份人事模板未发布 + DEPT_LEADER 规则 + 业务键映射。
            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_template WHERE process_definition_key IN "
                            + "('hrTransfer', 'hrResign') AND status = 0 AND is_deleted = 0")));
            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_approver_rule r "
                            + "JOIN oa_process_template p ON p.id = r.process_template_id "
                            + "WHERE p.process_definition_key IN ('hrTransfer', 'hrResign') "
                            + "AND r.task_definition_key = 'deptLeaderReview' "
                            + "AND r.source_type = 'DEPT_LEADER' AND r.is_deleted = 0")));
            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_business_template b "
                            + "JOIN oa_process_template p ON p.template_id = b.process_template_id "
                            + "WHERE b.business_type IN ('hr.transfer', 'hr.resign') "
                            + "AND p.process_definition_key IN ('hrTransfer', 'hrResign') "
                            + "AND b.is_deleted = 0")));

            int[] before = hrSeedCounts(statement);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(HR_SEED));
            int[] after = hrSeedCounts(statement);
            assertEquals(before[0], after[0], "重放不得新增演示岗位");
            assertEquals(before[1], after[1], "重放不得新增员工档案");
            assertEquals(before[2], after[2], "重放不得新增劳动合同");
            assertEquals(before[3], after[3], "重放不得新增人事模板/规则/映射");
        }
    }

    @Test
    void demoExpenseSeedIsCompleteAndReplaySafe() throws SQLException {
        migrate();

        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement()) {
            // 未发布的报销模板 + DEPT_LEADER 规则 + expense.claim 业务键映射。
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_template WHERE process_definition_key = 'expenseClaim' "
                            + "AND status = 0 AND is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_approver_rule r "
                            + "JOIN oa_process_template p ON p.id = r.process_template_id "
                            + "WHERE p.process_definition_key = 'expenseClaim' "
                            + "AND r.task_definition_key = 'deptLeaderReview' "
                            + "AND r.source_type = 'DEPT_LEADER' AND r.is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_business_template b "
                            + "JOIN oa_process_template p ON p.template_id = b.process_template_id "
                            + "WHERE b.business_type = 'expense.claim' "
                            + "AND p.process_definition_key = 'expenseClaim' AND b.is_deleted = 0")));

            // 演示报销单四张：alice 已通过待付款 / alice 审批中 / bob 已付款 / alice 草稿。
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim c JOIN sys_user u ON u.id = c.applicant_id "
                            + "WHERE u.username = 'alice' AND c.status = 2 AND c.pay_status = 0 "
                            + "AND c.total_amount = 420.00 AND c.is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim c JOIN sys_user u ON u.id = c.applicant_id "
                            + "WHERE u.username = 'alice' AND c.status = 1 AND c.pay_status = 0 "
                            + "AND c.total_amount = 88.00 AND c.is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim c JOIN sys_user u ON u.id = c.applicant_id "
                            + "WHERE u.username = 'bob' AND c.status = 2 AND c.pay_status = 1 "
                            + "AND c.paid_time IS NOT NULL AND c.total_amount = 120.00 AND c.is_deleted = 0")));
            // 草稿（#387）：演示「编辑/删除/提交」与「草稿不进台账」两侧语义。
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim c JOIN sys_user u ON u.id = c.applicant_id "
                            + "WHERE u.username = 'alice' AND c.status = 0 AND c.submit_time IS NULL "
                            + "AND c.total_amount = 45.00 AND c.is_deleted = 0")));
            // 每张单都挂在演示部门上（部门负责人审批与台账数据范围都按它解析）。
            assertEquals(4, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim c JOIN sys_dept d ON d.id = c.dept_id "
                            + "WHERE d.name = '演示部门' AND c.is_deleted = 0")));

            // 明细与发票：四条明细（合计与单头一致）、一张发票。
            assertEquals(4, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_claim_item WHERE is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM expense_invoice WHERE invoice_no = 'DEMO-INV-001' "
                            + "AND is_deleted = 0")));

            int[] before = expenseSeedCounts(statement);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(EXPENSE_SEED));
            int[] after = expenseSeedCounts(statement);
            assertEquals(before[0], after[0], "重放不得新增报销单/明细/发票");
            assertEquals(before[1], after[1], "重放不得新增报销模板/规则/映射");
        }
    }

    /** 报销单 / 明细+发票 / 报销模板规则映射三组行数。 */
    private static int[] expenseSeedCounts(Statement statement) throws SQLException {
        return new int[]{
                intValue(statement.executeQuery("SELECT COUNT(*) FROM expense_claim"))
                        + intValue(statement.executeQuery("SELECT COUNT(*) FROM expense_claim_item"))
                        + intValue(statement.executeQuery("SELECT COUNT(*) FROM expense_invoice")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_process_template WHERE process_definition_key = 'expenseClaim'"))
                        + intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_process_approver_rule r "
                                + "JOIN oa_process_template p ON p.id = r.process_template_id "
                                + "WHERE p.process_definition_key = 'expenseClaim'"))
                        + intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_business_template WHERE business_type = 'expense.claim'"))
        };
    }

    @Test
    void demoScheduleSeedIsCompleteAndReplaySafe() throws SQLException {
        migrate();

        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement()) {
            // 两间演示会议室：一间免审、一间需审批，都配开放时段。
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM meeting_room WHERE name = '301 小会议室' AND need_approval = 0 "
                            + "AND open_start = '09:00:00' AND open_end = '18:00:00' AND status = 1 "
                            + "AND is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM meeting_room WHERE name = '302 大会议室' AND need_approval = 1 "
                            + "AND open_start = '09:00:00' AND open_end = '18:00:00' AND status = 1 "
                            + "AND is_deleted = 0")));

            // admin 划入演示部门（DEPT_LEADER 按发起人部门解析）。
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_user u JOIN sys_dept d ON d.id = u.dept_id "
                            + "WHERE u.username = 'admin' AND d.name = '演示部门' AND u.is_deleted = 0")));

            // 未发布模板 + DEPT_LEADER 规则 + 业务键映射。
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_template WHERE process_definition_key = 'scheduleBooking' "
                            + "AND status = 0 AND is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_process_approver_rule r "
                            + "JOIN oa_process_template p ON p.id = r.process_template_id "
                            + "WHERE p.process_definition_key = 'scheduleBooking' "
                            + "AND r.task_definition_key = 'deptLeaderReview' "
                            + "AND r.source_type = 'DEPT_LEADER' AND r.is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM oa_business_template b "
                            + "JOIN oa_process_template p ON p.template_id = b.process_template_id "
                            + "WHERE b.business_type = 'schedule.room_booking' "
                            + "AND p.process_definition_key = 'scheduleBooking' AND b.is_deleted = 0")));

            int[] before = scheduleSeedCounts(statement);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(SCHEDULE_SEED));
            int[] after = scheduleSeedCounts(statement);
            assertEquals(before[0], after[0], "重放不得新增会议室");
            assertEquals(before[1], after[1], "重放不得新增日程模板/规则/映射");
        }
    }

    @Test
    void demoKbSeedIsCompleteAndReplaySafe() throws SQLException {
        migrate();

        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             Statement statement = connection.createStatement()) {
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM kb_space WHERE name = '团队公共空间' "
                            + "AND visibility = 'ALL_READ' AND status = 1 AND is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM kb_space WHERE name = '研发项目空间' "
                            + "AND visibility = 'RESTRICTED' AND status = 1 AND is_deleted = 0")));

            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM kb_doc d JOIN kb_space s ON s.id = d.space_id "
                            + "WHERE s.name = '团队公共空间' AND d.node_type = 'FOLDER' "
                            + "AND d.title IN ('入职指南', '制度规范') AND d.is_deleted = 0")));
            assertEquals(2, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM kb_doc d JOIN kb_space s ON s.id = d.space_id "
                            + "WHERE s.name = '团队公共空间' AND d.node_type = 'DOC' AND d.status = 1 "
                            + "AND d.title IN ('新员工入职必读', '研发协作与值班规范') AND d.is_deleted = 0")));

            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM kb_space_member m "
                            + "JOIN kb_space s ON s.id = m.space_id "
                            + "JOIN sys_dept d ON d.id = m.target_id "
                            + "WHERE s.name = '研发项目空间' AND m.target_type = 'DEPT' "
                            + "AND d.name = '演示部门'")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM kb_doc d JOIN kb_space s ON s.id = d.space_id "
                            + "WHERE s.name = '研发项目空间' AND d.node_type = 'DOC' "
                            + "AND d.status = 0 AND d.title = '项目周报草稿' AND d.is_deleted = 0")));
            assertEquals(1, intValue(statement.executeQuery(
                    "SELECT COUNT(*) FROM kb_doc_member dm "
                            + "JOIN kb_doc d ON d.id = dm.doc_id "
                            + "JOIN sys_user u ON u.id = dm.target_id "
                            + "WHERE d.title = '项目里程碑与接口约定' AND dm.target_type = 'USER' "
                            + "AND u.username = 'alice' AND dm.role = 'EDIT'")));

            int[] before = kbSeedCounts(statement);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(KB_SEED));
            int[] after = kbSeedCounts(statement);
            assertEquals(before[0], after[0], "重放不得新增知识空间");
            assertEquals(before[1], after[1], "重放不得新增知识空间成员");
            assertEquals(before[2], after[2], "重放不得新增目录或文档");
            assertEquals(before[3], after[3], "重放不得新增文档级分享");
        }
    }

    /** 知识库空间 / 空间成员 / 目录文档 / 文档成员四组行数。 */
    private static int[] kbSeedCounts(Statement statement) throws SQLException {
        return new int[]{
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM kb_space WHERE name IN ('团队公共空间', '研发项目空间')")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM kb_space_member m JOIN kb_space s ON s.id = m.space_id "
                                + "WHERE s.name IN ('团队公共空间', '研发项目空间')")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM kb_doc d JOIN kb_space s ON s.id = d.space_id "
                                + "WHERE s.name IN ('团队公共空间', '研发项目空间')")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM kb_doc_member dm JOIN kb_doc d ON d.id = dm.doc_id "
                                + "WHERE d.title = '项目里程碑与接口约定'"))
        };
    }

    /** 会议室 / 日程模板规则映射两组行数。 */
    private static int[] scheduleSeedCounts(Statement statement) throws SQLException {
        return new int[]{
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM meeting_room WHERE name IN ('301 小会议室', '302 大会议室')")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_process_template WHERE process_definition_key = "
                                + "'scheduleBooking'"))
                        + intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_process_approver_rule r "
                                + "JOIN oa_process_template p ON p.id = r.process_template_id "
                                + "WHERE p.process_definition_key = 'scheduleBooking'"))
                        + intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_business_template WHERE business_type = "
                                + "'schedule.room_booking'"))
        };
    }

    /** 岗位 / 档案 / 合同 / 人事模板规则映射四组行数。 */
    private static int[] hrSeedCounts(Statement statement) throws SQLException {
        return new int[]{
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM sys_post WHERE post_code IN "
                                + "('demo-specialist', 'demo-manager')")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM hr_employee WHERE employee_no LIKE 'EMP000%'")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM hr_employee_contract WHERE remark = '演示合同（30 天内到期）'")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_process_template WHERE process_definition_key IN "
                                + "('hrTransfer', 'hrResign')"))
                        + intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_process_approver_rule r "
                                + "JOIN oa_process_template p ON p.id = r.process_template_id "
                                + "WHERE p.process_definition_key IN ('hrTransfer', 'hrResign')"))
                        + intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_business_template WHERE business_type IN "
                                + "('hr.transfer', 'hr.resign')"))
        };
    }

    private static void migrate() {
        Flyway.configure()
                .dataSource(URL, "sa", "")
                .locations("classpath:db/h2migration", "classpath:db/h2demomigration")
                .load()
                .migrate();
    }

    /** 部门归属 / 班次组员 / 节假日 / 发放流水 / 模板规则映射五组行数。 */
    private static int[] seedCounts(Statement statement) throws SQLException {
        return new int[]{
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM sys_dept WHERE name = '演示部门' AND is_deleted = 0")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM attendance_group_member m "
                                + "JOIN attendance_group g ON g.id = m.group_id "
                                + "WHERE g.name = '演示考勤组'")),
                intValue(statement.executeQuery("SELECT COUNT(*) FROM attendance_holiday")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM attendance_leave_ledger WHERE entry_type = 1")),
                intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_process_template WHERE process_definition_key IN "
                                + "('attendanceLeave', 'attendanceOvertime')"))
                        + intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_process_approver_rule"))
                        + intValue(statement.executeQuery(
                        "SELECT COUNT(*) FROM oa_business_template"))
        };
    }

    private static int intValue(ResultSet result) throws SQLException {
        result.next();
        return result.getInt(1);
    }
}
