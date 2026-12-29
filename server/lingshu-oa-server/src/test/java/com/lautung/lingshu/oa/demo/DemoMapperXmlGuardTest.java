package com.lautung.lingshu.oa.demo;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * demo mapper XML 护栏（#457，ADR 0050/0086）：手写 XML 不吃实体的 {@code @TableLogic}，
 * 原 #457 搬入的演示种子 SQL 大多显式写 {@code is_deleted = 0}，少量原 SQL 按主键/硬删关系表
 * 本就没有存活谓词——白名单明确锁定，防止后续误改。参数一律 {@code #{}} 禁止 {@code ${}}。
 */
class DemoMapperXmlGuardTest {

    private static final List<String> DEMO_MAPPERS = List.of(
            "/com/lautung/lingshu/oa/demo/mapper/xml/DemoApprovalMapper.xml",
            "/com/lautung/lingshu/oa/demo/mapper/xml/DemoAttendanceMapper.xml",
            "/com/lautung/lingshu/oa/demo/mapper/xml/DemoExpenseMapper.xml",
            "/com/lautung/lingshu/oa/demo/mapper/xml/DemoHrMapper.xml",
            "/com/lautung/lingshu/oa/demo/mapper/xml/DemoScenarioMapper.xml",
            "/com/lautung/lingshu/oa/demo/mapper/xml/DemoScheduleMapper.xml");

    /**
     * #457 原样搬入的 SQL 里刻意不带 {@code is_deleted} 谓词的语句（不得随手改 SQL 行为）：
     * <ul>
     *   <li>{@code updatePendingBookingTimes}/{@code updateEventToTodayMorning}/
     *       {@code updateEventToTomorrowAfternoon}：原 SQL 按主键 id 更新，没有存活过滤；</li>
     *   <li>{@code schedule_event_attendee} 与 {@code attendance_holiday} 是硬删表（没有 is_deleted 列），
     *       相关语句保留无 {@code is_deleted} 语义。</li>
     * </ul>
     * 其余全部演示语句必须显式含 {@code is_deleted}。新增/改动 SQL 触及本白名单需显式评审。
     */
    private static final Set<String> STATEMENTS_WITHOUT_LIVENESS = Set.of(
            "DemoAttendanceMapper.insertHolidayIfAbsent",
            "DemoScheduleMapper.updateEventToTodayMorning",
            "DemoScheduleMapper.updateEventToTomorrowAfternoon",
            "DemoScheduleMapper.countAttendee",
            "DemoScheduleMapper.updateAttendeeResponse",
            "DemoScheduleMapper.insertAttendee");

    /**
     * #457 盘点里原 SQL 刻意不按 {@code status} 过滤的语句（保持原演示种子/幂等语义）：
     * 审批模板查询、carol 统计、演示场景判重、日程演示按组织者/标题查行以及跨状态判重计数的
     * {@code countBookingsByRoomAndSubject}；会议室按名称查询只在 {@code selectEnabledRoomIdsByName}
     * 认 {@code status = 1}，{@code selectRoomIdsByName} 保留原 firstRoomId 的不筛 status 语义。
     * 预约更新链（{@code selectPendingBookingIds}/{@code updatePendingBookingTimes}/
     * {@code updateTomorrowActiveBooking}）已收口为必须显式过滤 {@code status}（#485）。
     */
    private static final Set<String> STATEMENTS_WITHOUT_STATUS_FILTER = Set.of(
            "DemoApprovalMapper.selectIdsByProcessDefinitionKey",
            "DemoScenarioMapper.countDistinctCopiedProcessIdsForCarol",
            "DemoScenarioMapper.updateJobNameAndRemark",
            "DemoScenarioMapper.findScenario",
            "DemoScheduleMapper.countBookingsByRoomAndSubject",
            "DemoScheduleMapper.selectRoomIdsByName",
            "DemoScheduleMapper.selectDeptIdByUserId",
            "DemoScheduleMapper.selectEventIdsByOrganizerAndTitle",
            "DemoScheduleMapper.selectLatestEventId",
            "DemoScheduleMapper.countAttendee",
            "DemoScheduleMapper.selectUserIdsByUsername");

    private static final Set<String> BOOKING_STATUS_GUARDED_STATEMENTS = Set.of(
            "DemoScheduleMapper.selectPendingBookingIds",
            "DemoScheduleMapper.updatePendingBookingTimes",
            "DemoScheduleMapper.updateTomorrowActiveBooking");

    /**
     * #457 原样搬入的 SQL 里没有任何请求参数的语句：carol 用户名是原 SQL 的字面量
     * {@code 'carol'}，不来自入参，因此没有 {@code #{}} 占位符；其余语句都必须绑定参数。
     */
    private static final Set<String> STATEMENTS_WITHOUT_PARAMETERS = Set.of(
            "DemoScenarioMapper.countDistinctCopiedProcessIdsForCarol");

    /** 只匹配谓词形态的 status 条件，避免把 SELECT 列表里的 status 列误判成过滤。 */
    private static final Pattern STATUS_PREDICATE =
            Pattern.compile("\\bstatus\\s*(=|<>|!=|<|>|in\\b)");

    @Test
    void everyDemoStatementUsesBoundParametersOnly() throws Exception {
        List<Statement> statements = statements();
        assertFalse(statements.isEmpty(), "demo XML 里没解析到任何语句");
        for (Statement statement : statements) {
            assertFalse(statement.raw().contains("${"),
                    statement.key() + " 不得使用 ${} 拼接 SQL");
            assertFalse(statement.sql().contains("${"),
                    statement.key() + " 的语句不得使用 ${} 拼接 SQL");
            if (!STATEMENTS_WITHOUT_PARAMETERS.contains(statement.key())) {
                assertTrue(statement.sql().contains("#{"),
                        statement.key() + " 必须用 #{} 绑定参数");
            }
        }
    }

    @Test
    void livenessPredicatesMatchTheLockedOriginalSqlInventory() throws Exception {
        Set<String> withoutLiveness = new LinkedHashSet<>();
        for (Statement statement : statements()) {
            if (!statement.sql().toLowerCase().contains("is_deleted")) {
                withoutLiveness.add(statement.key());
            }
        }
        assertEquals(STATEMENTS_WITHOUT_LIVENESS, withoutLiveness,
                "演示 XML 缺 is_deleted 的语句集合必须与 #457 原 SQL 白名单一致；新增 SQL 需显式存活过滤");
    }

    @Test
    void originalSqlSpecialCasesKeepTheirUnfilteredSemantics() throws Exception {
        Map<String, String> byKey = new LinkedHashMap<>();
        for (Statement statement : statements()) {
            byKey.put(statement.key(), statement.sql().toLowerCase());
        }

        String carol = byKey.get("DemoScenarioMapper.countDistinctCopiedProcessIdsForCarol");
        assertNotNull(carol);
        assertTrue(carol.contains("c.is_deleted = 0"));
        assertFalse(carol.contains("u.is_deleted"),
                "carol 统计保留原口径：JOIN sys_user 不滤 u.is_deleted");

        for (String key : STATEMENTS_WITHOUT_STATUS_FILTER) {
            String sql = byKey.get(key);
            assertNotNull(sql, "缺少语句 " + key);
            assertFalse(STATUS_PREDICATE.matcher(sql).find(),
                    key + " 原 SQL 不筛 status，不得补 status 条件改变演示语义");
        }

        for (String key : BOOKING_STATUS_GUARDED_STATEMENTS) {
            String sql = byKey.get(key);
            assertNotNull(sql, "缺少语句 " + key);
            assertTrue(STATUS_PREDICATE.matcher(sql).find(),
                    key + " 必须显式按 status 过滤，避免覆盖已生效/终态预约（#485）");
        }

        String insertHoliday = byKey.get("DemoAttendanceMapper.insertHolidayIfAbsent");
        assertNotNull(insertHoliday);
        assertFalse(insertHoliday.contains("create_time"),
                "attendance_holiday 已有 V139 默认时间，手写 XML 插入不得显式写 create_time");
        assertFalse(insertHoliday.contains("update_time"),
                "attendance_holiday 已有 V139 默认时间，手写 XML 插入不得显式写 update_time");
    }

    private static List<Statement> statements() throws Exception {
        List<Statement> statements = new ArrayList<>();
        for (String resource : DEMO_MAPPERS) {
            String mapper = resource.substring(resource.lastIndexOf('/') + 1).replace(".xml", "");
            String raw = raw(resource);
            Document document = parse(resource);
            for (String tag : List.of("select", "insert", "update", "delete")) {
                NodeList nodes = document.getElementsByTagName(tag);
                for (int i = 0; i < nodes.getLength(); i++) {
                    Element statement = (Element) nodes.item(i);
                    statements.add(new Statement(
                            mapper + "." + statement.getAttribute("id"),
                            raw,
                            sqlText(statement)));
                }
            }
        }
        return statements;
    }

    private static String raw(String resource) throws Exception {
        try (InputStream mapper = DemoMapperXmlGuardTest.class.getResourceAsStream(resource)) {
            assertNotNull(mapper, "mapper XML 不在测试 classpath 上: " + resource);
            return new String(mapper.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** 只收文本/CDATA：注释里写到的 is_deleted 不算数。 */
    private static String sqlText(Node node) {
        StringBuilder text = new StringBuilder();
        collectText(node, text);
        return text.toString();
    }

    private static void collectText(Node node, StringBuilder text) {
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() == Node.TEXT_NODE
                    || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                text.append(child.getNodeValue());
            } else if (child.getNodeType() == Node.ELEMENT_NODE) {
                collectText(child, text);
            }
        }
    }

    private static Document parse(String resource) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        // mapper 的 DOCTYPE 指向 mybatis.org 的 DTD：这条断言不该依赖网络可达。
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setFeature("http://xml.org/sax/features/validation", false);
        try (InputStream mapper = DemoMapperXmlGuardTest.class.getResourceAsStream(resource)) {
            assertNotNull(mapper, "mapper XML 不在测试 classpath 上: " + resource);
            return factory.newDocumentBuilder().parse(mapper);
        }
    }

    private record Statement(String key, String raw, String sql) {
    }
}
