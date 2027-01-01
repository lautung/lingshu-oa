package com.lautung.lingshu.oa.kb;

import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #393 目录树移动、8 级深度上限、成环拦截、非空目录禁删与标题检索合同测试（ADR 0081）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_kb_tree;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class KbFolderTreeContractTest {

    private static final long ADMIN_USER = 39320L;
    private static final long EDITOR_A = 39321L;
    private static final long EDITOR_B = 39322L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    private long spaceId;
    private long otherSpaceId;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't393-tree-admin', 'pwd', '树管理员', 1, 0)", ADMIN_USER);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't393-tree-eda', 'pwd', '编辑A', 1, 0)", EDITOR_A);
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, is_deleted) "
                + "VALUES (?, 't393-tree-edb', 'pwd', '编辑B', 1, 0)", EDITOR_B);

        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES ('T393树空间', 'ALL_EDIT', ?, 1, 0, 0)", ADMIN_USER);
        spaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = 'T393树空间' AND is_deleted = 0", Long.class);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'ADMIN')", spaceId, ADMIN_USER);

        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES ('T393他空间', 'ALL_EDIT', ?, 1, 0, 0)", ADMIN_USER);
        otherSpaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = 'T393他空间' AND is_deleted = 0", Long.class);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'ADMIN')", otherSpaceId, ADMIN_USER);
    }

    @AfterEach
    void resetFixtures() {
        jdbcTemplate.execute("DELETE FROM kb_chunk");
        jdbcTemplate.execute("DELETE FROM kb_index_outbox");
        jdbcTemplate.execute("DELETE FROM kb_doc_member");
        jdbcTemplate.execute("DELETE FROM kb_doc_version");
        jdbcTemplate.execute("DELETE FROM kb_doc");
        jdbcTemplate.execute("DELETE FROM kb_space_member");
        jdbcTemplate.execute("DELETE FROM kb_space");
        jdbcTemplate.execute("DELETE FROM sys_user WHERE id IN (39320, 39321, 39322)");
    }

    @Test
    void treeDepthLimitCycleCheckSubtreeMoveAndDeleteGuards() throws Exception {
        String editorAToken = authTokens.token(EDITOR_A, "t393-tree-eda");
        String editorBToken = authTokens.token(EDITOR_B, "t393-tree-edb");
        String adminToken = authTokens.token(ADMIN_USER, "t393-tree-admin");

        // 连续创建 8 级目录
        long parentId = 0L;
        long[] chain = new long[8];
        for (int level = 1; level <= 8; level++) {
            mockMvc.perform(post("/admin/kb/work/folders")
                            .header("token", editorAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"spaceId\":" + spaceId + ",\"parentId\":" + parentId
                                    + ",\"title\":\"层级" + level + "\",\"sortNo\":" + level + "}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            parentId = jdbcTemplate.queryForObject(
                    "SELECT id FROM kb_doc WHERE space_id = ? AND title = ? AND is_deleted = 0",
                    Long.class, spaceId, "层级" + level);
            chain[level - 1] = parentId;
        }
        // FOLDER 的 content 必须为 NULL
        assertNull(jdbcTemplate.queryForObject(
                "SELECT content FROM kb_doc WHERE id = ?", String.class, chain[0]));

        // 第 9 级目录被 201 拦截
        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", editorAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"parentId\":" + chain[7] + ",\"title\":\"第9级\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("8 级")));

        // 另建一棵 2 级子树：subRoot -> subChild
        long subRoot = createFolder(editorAToken, spaceId, 0L, "子树根");
        long subChild = createFolder(editorAToken, spaceId, subRoot, "子树叶");

        // 把 2 级子树移动到第 7 级下（7 + 2 = 9 > 8），被 201 拦截
        mockMvc.perform(put("/admin/kb/work/nodes/" + subRoot + "/move")
                        .header("token", editorAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + chain[6] + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("8 级")));

        // 成环拦截：把 subRoot 移动到自身或 subChild 下（201）
        mockMvc.perform(put("/admin/kb/work/nodes/" + subRoot + "/move")
                        .header("token", editorAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + subRoot + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("自身")));
        mockMvc.perform(put("/admin/kb/work/nodes/" + subRoot + "/move")
                        .header("token", editorAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + subChild + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("子目录")));

        // 跨空间移动拦截（201）
        long otherFolder = createFolder(adminToken, otherSpaceId, 0L, "他空间目录");
        mockMvc.perform(put("/admin/kb/work/nodes/" + subRoot + "/move")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + otherFolder + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("同空间有效目录")));

        // 合法子树移动：把 subRoot 移动到第 2 级（chain[1]）下，整棵子树 ancestors 同步重算
        mockMvc.perform(put("/admin/kb/work/nodes/" + subRoot + "/move")
                        .header("token", editorAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + chain[1] + ",\"sortNo\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.parentId").value(chain[1]));

        String expectedRootAncestors = ",0," + chain[0] + "," + chain[1] + ",";
        String expectedChildAncestors = expectedRootAncestors + subRoot + ",";
        assertEquals(expectedRootAncestors, jdbcTemplate.queryForObject(
                "SELECT ancestors FROM kb_doc WHERE id = ?", String.class, subRoot));
        assertEquals(expectedChildAncestors, jdbcTemplate.queryForObject(
                "SELECT ancestors FROM kb_doc WHERE id = ?", String.class, subChild));

        // 重命名目录
        mockMvc.perform(put("/admin/kb/work/folders")
                        .header("token", editorAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + subChild + ",\"title\":\"子树叶改名\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("子树叶改名"));

        // 非空目录禁删（201）
        mockMvc.perform(delete("/admin/kb/work/folders/" + subRoot).header("token", editorAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("仍有子节点")));

        // 他人（EDITOR_B）删 EDITOR_A 创建的空目录被 205 拦截
        mockMvc.perform(delete("/admin/kb/work/folders/" + subChild).header("token", editorBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 空间 ADMIN 可删空目录
        mockMvc.perform(delete("/admin/kb/work/folders/" + subChild).header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM kb_doc WHERE id = ?", Integer.class, subChild));
    }

    @Test
    void titleSearchRespectsDraftIsolationAndLikeMatch() throws Exception {
        String adminToken = authTokens.token(ADMIN_USER, "t393-tree-admin");
        String editorBToken = authTokens.token(EDITOR_B, "t393-tree-edb");

        jdbcTemplate.update("INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, status, sort_no, created_by, updated_by, is_deleted) "
                + "VALUES (?, 0, ',0,', 'DOC', '发布版_接口规范', 1, 1, ?, ?, 0)", spaceId, ADMIN_USER, ADMIN_USER);
        jdbcTemplate.update("INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, status, sort_no, created_by, updated_by, is_deleted) "
                + "VALUES (?, 0, ',0,', 'DOC', '草稿版_接口规范', 0, 2, ?, ?, 0)", spaceId, ADMIN_USER, ADMIN_USER);

        // 编辑 B 仅能搜到已发布文档
        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/search")
                        .param("keyword", "接口规范")
                        .header("token", editorBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("发布版_接口规范")))
                .andExpect(jsonPath("$.data[*].title", not(hasItem("草稿版_接口规范"))));

        // 空间 ADMIN 可搜到两篇
        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/search")
                        .param("keyword", "接口规范")
                        .header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("发布版_接口规范")))
                .andExpect(jsonPath("$.data[*].title", hasItem("草稿版_接口规范")));
    }

    @Test
    void emptyKeywordSearchRejectsCrossSpaceSharedUser() throws Exception {
        String editorBToken = authTokens.token(EDITOR_B, "t393-tree-edb");

        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES ('T393私有A', 'PRIVATE', ?, 1, 0, 0)", ADMIN_USER);
        long privateSpaceA = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = 'T393私有A' AND is_deleted = 0", Long.class);
        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES ('T393私有B', 'PRIVATE', ?, 1, 0, 0)", ADMIN_USER);
        long privateSpaceB = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = 'T393私有B' AND is_deleted = 0", Long.class);

        jdbcTemplate.update("INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, status, sort_no, created_by, updated_by, is_deleted) "
                + "VALUES (?, 0, ',0,', 'DOC', 'A空间共享文档', 1, 1, ?, ?, 0)", privateSpaceA, ADMIN_USER, ADMIN_USER);
        long sharedDocId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_doc WHERE space_id = ? AND title = 'A空间共享文档' AND is_deleted = 0",
                Long.class, privateSpaceA);
        jdbcTemplate.update("INSERT INTO kb_doc_member (doc_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'READ')", sharedDocId, EDITOR_B);

        mockMvc.perform(get("/admin/kb/work/spaces/" + privateSpaceB + "/search")
                        .param("keyword", "")
                        .header("token", editorBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    /**
     * 结构写只覆盖结构列（#398 复审 HIGH）：文档移动后正文与标题必须原样保留。
     *
     * <p>回归的是「整行 {@code updateById} 回写」的缺陷——引导读会带出整个实体，整行写回
     * 会把并发编辑过的正文改成引导时的旧值（真库已复现正文被回滚）。H2 抓不到快照语义，
     * 但能固定「移动不碰正文字段」这一形状。
     */
    @Test
    void movingADocumentKeepsItsBodyAndTitle() throws Exception {
        String adminToken = authTokens.token(ADMIN_USER, "t393-tree-admin");
        long target = createFolder(adminToken, spaceId, 0L, "移动目标目录");

        jdbcTemplate.update("INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, content, "
                + "status, sort_no, created_by, updated_by, is_deleted) "
                + "VALUES (?, 0, ',0,', 'DOC', '移动文档', '<p>原始正文</p>', 1, 1, ?, ?, 0)",
                spaceId, ADMIN_USER, ADMIN_USER);
        long docId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_doc WHERE space_id = ? AND title = '移动文档' AND is_deleted = 0",
                Long.class, spaceId);

        // 模拟并发编辑：移动前正文已经被改过（整行回写会把它改回旧值）。
        jdbcTemplate.update("UPDATE kb_doc SET content = '<p>并发编辑后的正文</p>' WHERE id = ?", docId);

        mockMvc.perform(put("/admin/kb/work/nodes/" + docId + "/move")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + target + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.parentId").value(target));

        assertEquals(target, jdbcTemplate.queryForObject(
                "SELECT parent_id FROM kb_doc WHERE id = ?", Long.class, docId));
        assertEquals("<p>并发编辑后的正文</p>", jdbcTemplate.queryForObject(
                "SELECT content FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals("移动文档", jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId));
    }

    /** 并发建子目录与删目录在同一空间行锁上串行：绝不能在已删目录下留下存活孤儿。 */
    @Test
    void concurrentCreateChildAndRemoveFolderNeverLeavesOrphanChild() throws Exception {
        String adminToken = authTokens.token(ADMIN_USER, "t393-tree-admin");
        long folderId = createFolder(adminToken, spaceId, 0L, "并发删除目录");
        String[] bodies = new String[2];
        List<Runnable> actions = new ArrayList<>();
        actions.add(() -> {
            try {
                bodies[0] = mockMvc.perform(post("/admin/kb/work/folders")
                                .header("token", adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"spaceId\":" + spaceId + ",\"parentId\":" + folderId
                                        + ",\"title\":\"并发子目录\"}"))
                        .andReturn().getResponse().getContentAsString();
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        });
        actions.add(() -> {
            try {
                bodies[1] = mockMvc.perform(delete("/admin/kb/work/folders/" + folderId)
                                .header("token", adminToken))
                        .andReturn().getResponse().getContentAsString();
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        });

        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        for (Throwable error : errors) {
            assertNull(error, () -> "并发目录写不得泄漏底层异常: " + error);
        }
        int createCode = JsonPath.read(bodies[0], "$.code");
        int deleteCode = JsonPath.read(bodies[1], "$.code");
        int folderDeleted = jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM kb_doc WHERE id = ?", Integer.class, folderId);
        if (folderDeleted == 0) {
            assertEquals(200, createCode, bodies[0]);
            assertEquals(201, deleteCode, bodies[1]);
            assertEquals("目录下仍有子节点，无法删除", JsonPath.read(bodies[1], "$.message"));
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM kb_doc WHERE parent_id = ? AND title = '并发子目录' "
                            + "AND is_deleted = 0", Integer.class, folderId));
        } else {
            assertEquals(200, deleteCode, bodies[1]);
            assertEquals(201, createCode, bodies[0]);
            assertEquals("目标父目录不存在或不是有效目录", JsonPath.read(bodies[0], "$.message"));
            assertEquals(0, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM kb_doc WHERE parent_id = ? AND is_deleted = 0",
                    Integer.class, folderId));
        }
        assertTrue(folderDeleted == 0 || folderDeleted == 1);
    }

    /**
     * 归档空间的 myRole 保留原始角色（#398 第 15 项）：降级只影响「能不能写」，
     * 不该让空间管理员在前端丢掉管理标志（否则连只读的协作者抽屉都打不开）。
     */
    @Test
    void archivedSpaceKeepsRawRoleInSpaceListButStaysReadOnly() throws Exception {
        String adminToken = authTokens.token(ADMIN_USER, "t393-tree-admin");
        long archivedSpaceId = insertSpace("T393归档空间", "ALL_EDIT", ADMIN_USER, 0);
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, 'USER', ?, 'ADMIN')", archivedSpaceId, ADMIN_USER);

        mockMvc.perform(get("/admin/kb/work/spaces").header("token", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id==" + archivedSpaceId + ")].myRole", hasItem("ADMIN")))
                .andExpect(jsonPath("$.data[?(@.id==" + archivedSpaceId + ")].status", hasItem(0)));

        // 写路径仍按归档拒绝（201 只读），不因为 myRole 是 ADMIN 就放行。
        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + archivedSpaceId + ",\"parentId\":0,\"title\":\"归档新建\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("只读")));
    }

    @Test
    void invalidFolderAndMovePayloadsAreRejectedBeforeLockOrPermission() throws Exception {
        String editorAToken = authTokens.token(EDITOR_A, "t393-tree-eda");
        long privateSpace = insertSpace("T393边界私有空间", "PRIVATE", ADMIN_USER, 1);
        jdbcTemplate.update("INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, content, "
                + "status, sort_no, created_by, updated_by, is_deleted) "
                + "VALUES (?, 0, ',0,', 'DOC', '边界移动文档', '<p>正文</p>', 1, 1, ?, ?, 0)",
                privateSpace, ADMIN_USER, ADMIN_USER);
        long docId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_doc WHERE space_id = ? AND title = '边界移动文档' AND is_deleted = 0",
                Long.class, privateSpace);

        // 无空间角色的用户提交负 parentId / targetParentId：DTO 约束先于拿锁与权限判定。
        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", editorAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + privateSpace + ",\"parentId\":-1,\"title\":\"越界目录\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标父目录不存在或不是有效目录"));

        mockMvc.perform(put("/admin/kb/work/nodes/" + docId + "/move")
                        .header("token", editorAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标父节点必须为同空间有效目录"));
    }

    private long createFolder(String token, long targetSpaceId, long parentId, String title) throws Exception {
        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + targetSpaceId + ",\"parentId\":" + parentId
                                + ",\"title\":\"" + title + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return jdbcTemplate.queryForObject(
                "SELECT id FROM kb_doc WHERE space_id = ? AND title = ? AND is_deleted = 0",
                Long.class, targetSpaceId, title);
    }

    private long insertSpace(String name, String visibility, long ownerId, int status) {
        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0, 0)", name, visibility, ownerId, status);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = ? AND is_deleted = 0", Long.class, name);
    }
}
