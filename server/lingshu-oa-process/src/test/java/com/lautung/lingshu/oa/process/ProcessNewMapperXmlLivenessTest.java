package com.lautung.lingshu.oa.process;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #456 新写 process XML（抄送两张表 + 只读跨表小读）的存活过滤护栏（ADR 0050/0086）：
 * 手写 XML 不吃实体的 {@code @TableLogic}，每条读/写都得显式写存活谓词，参数一律 {@code #{}}
 * 禁止 {@code ${}} 拼接。{@code OaProcessMapper.xml} 另有
 * {@link OaProcessMapperXmlLivenessTest} 专管。
 */
public class ProcessNewMapperXmlLivenessTest {

    private static final List<String> NEW_MAPPERS = List.of(
            "/com/lautung/lingshu/oa/process/mapper/xml/OaProcessCcMapper.xml",
            "/com/lautung/lingshu/oa/process/mapper/xml/OaProcessCcRuleMapper.xml",
            "/com/lautung/lingshu/oa/process/mapper/xml/ProcessOrgReadMapper.xml");

    @Test
    public void everyNewStatementFiltersLivenessExplicitly() throws Exception {
        for (String resource : NEW_MAPPERS) {
            Document document = document(resource);
            List<Element> statements = new ArrayList<>();
            for (String tag : List.of("select", "insert", "update", "delete")) {
                NodeList nodes = document.getElementsByTagName(tag);
                for (int i = 0; i < nodes.getLength(); i++) {
                    statements.add((Element) nodes.item(i));
                }
            }
            // 防呆：解析不到语句时下面的循环会空转成绿。
            assertTrue(!statements.isEmpty(), resource + " 里没解析到任何语句");
            for (Element statement : statements) {
                String sql = normalize(sqlText(statement)).toLowerCase();
                assertTrue(sql.contains("is_deleted"),
                        resource + " 的语句 " + statement.getAttribute("id")
                                + " 没有显式存活过滤（ADR 0050）");
                assertTrue(!sql.contains("${"),
                        resource + " 的语句 " + statement.getAttribute("id")
                                + " 不得使用 ${} 拼接 SQL");
            }
        }
    }

    /**
     * 发起人回读沿用原 {@code SELECT username FROM sys_user WHERE id = ?} 不筛启用状态，
     * 仅按 ADR 0050 补未删过滤；部门负责人解析保留原 SQL 的启用+未删口径（ADR 0086 行为零变化）。
     */
    @Test
    public void initiatorLookupOnlyRequiresAliveWhileLeaderLookupRequiresEnabled() throws Exception {
        Document document = document(
                "/com/lautung/lingshu/oa/process/mapper/xml/ProcessOrgReadMapper.xml");
        Element initiator = selectById(document, "selectActiveUsernameById");
        Element deptLeaderInitiator = selectById(document, "selectAliveUserByUsername");
        Element leader = selectById(document, "selectEnabledUsernameById");
        assertNotNull(initiator);
        assertNotNull(deptLeaderInitiator);
        assertNotNull(leader);
        String initiatorSql = normalize(sqlText(initiator)).toLowerCase();
        String deptLeaderInitiatorSql = normalize(sqlText(deptLeaderInitiator)).toLowerCase();
        String leaderSql = normalize(sqlText(leader)).toLowerCase();
        assertTrue(initiatorSql.contains("u.is_deleted = 0"));
        assertFalse(initiatorSql.contains("u.status"),
                "发起人回读不得筛启用状态，否则停用发起人从可解析变成 201");
        assertTrue(deptLeaderInitiatorSql.contains("u.is_deleted = 0"));
        assertFalse(deptLeaderInitiatorSql.contains("u.status"),
                "部门负责人解析的发起人回读不得筛启用状态，否则停用发起人无法解析负责人（#467）");
        assertTrue(leaderSql.contains("u.status = 1"));
        assertTrue(leaderSql.contains("u.is_deleted = 0"));
    }

    private static Element selectById(Document document, String id) {
        NodeList selects = document.getElementsByTagName("select");
        for (int i = 0; i < selects.getLength(); i++) {
            Element select = (Element) selects.item(i);
            if (id.equals(select.getAttribute("id"))) {
                return select;
            }
        }
        return null;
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

    private static String normalize(String sql) {
        return sql.trim().replaceAll("\\s+", " ");
    }

    private static Document document(String resource) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        // mapper 的 DOCTYPE 指向 mybatis.org 的 DTD：这条断言不该依赖网络可达。
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setFeature("http://xml.org/sax/features/validation", false);
        try (InputStream mapper =
                     ProcessNewMapperXmlLivenessTest.class.getResourceAsStream(resource)) {
            assertNotNull(mapper, "mapper XML 不在测试 classpath 上: " + resource);
            return factory.newDocumentBuilder().parse(mapper);
        }
    }
}
