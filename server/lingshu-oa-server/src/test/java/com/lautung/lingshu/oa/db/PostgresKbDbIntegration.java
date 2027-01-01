package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import com.lautung.lingshu.oa.support.PostgresTestFixtures;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 知识空间、目录移动、单篇分享、草稿隔离与标题搜索在真实 PostgreSQL 上的 HTTP 合同
 * （#639 T05 / #645）。
 *
 * <p>重点验证 PG 侧 SQL：{@code KbDocMapper.replaceSubtreeAncestors} 的
 * {@code concat/substring/length} 子树路径重写、{@code lower(title) LIKE lower(?) escape '!'}
 * 的大小写不敏感与通配符转义、{@code kb_doc_member} 单篇扩权查询，以及 pg_trgm 扩展可用性。
 */
@PostgresDbIntegrationTest
class PostgresKbDbIntegration {

    private static final long DEPT_A = 3971L;
    private static final long DEPT_B = 3972L;
    private static final long SPACE_ADMIN = 39710L;
    private static final long EDITOR_A = 39711L;
    private static final long EDITOR_B = 39712L;
    private static final long READER = 39713L;
    private static final long OUTSIDER = 39714L;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_kb_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, "
                + "is_deleted) VALUES (?, 0, ?, ?, 1, 1, 0)", DEPT_A, ",0," + DEPT_A + ",", "PGKB研发部");
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, "
                + "is_deleted) VALUES (?, 0, ?, ?, 2, 1, 0)", DEPT_B, ",0," + DEPT_B + ",", "PGKB市场部");
        insertUser(SPACE_ADMIN, "pgkb_admin", "空间管理员", DEPT_A);
        insertUser(EDITOR_A, "pgkb_eda", "编辑甲", DEPT_A);
        insertUser(EDITOR_B, "pgkb_edb", "编辑乙", DEPT_B);
        insertUser(READER, "pgkb_reader", "只读成员", DEPT_A);
        insertUser(OUTSIDER, "pgkb_out", "空间外成员", null);
    }

    @AfterEach
    void cleanFixtures() {
        resetFixtures();
    }

    @Test
    void spaceMembershipPermissionMatrixAndDraftIsolationOnPostgres() throws Exception {
        String admin = adminToken();
        String spaceAdmin = token(SPACE_ADMIN, "pgkb_admin");
        String editorA = token(EDITOR_A, "pgkb_eda");
        String editorB = token(EDITOR_B, "pgkb_edb");
        String reader = token(READER, "pgkb_reader");
        String outsider = token(OUTSIDER, "pgkb_out");

        long spaceId = createSpace("PGKB受限空间", "RESTRICTED", admin, SPACE_ADMIN);
        addSpaceMember(spaceId, "USER", EDITOR_A, "EDIT", spaceAdmin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.role").value("EDIT"));
        addSpaceMember(spaceId, "USER", EDITOR_B, "EDIT", spaceAdmin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        addSpaceMember(spaceId, "DEPT", DEPT_A, "READ", spaceAdmin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.targetType").value("DEPT"));

        // 后台空间列表批量 COUNT：空空间 empty=true；其后的非空空间列表/删除保护再核一次。
        mockMvc.perform(get("/admin/kb/spaces").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id==" + spaceId + ")].empty",
                        hasItem(true)));

        // 空间外成员不可见受限空间，树入口 205。
        mockMvc.perform(get("/admin/kb/work/spaces").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id==" + spaceId + ")]").isEmpty());
        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/tree").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 部门成员命中 DEPT=READ：可见空间但写被拒；成员列表/协作者管理仅空间 ADMIN 可写。
        mockMvc.perform(get("/admin/kb/work/spaces").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id==" + spaceId + ")].myRole", hasItem("READ")));
        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", reader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"parentId\":0,\"title\":\"PGKB无权目录\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        addSpaceMember(spaceId, "USER", OUTSIDER, "READ", editorA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(put("/admin/kb/work/spaces/" + spaceId + "/members")
                        .header("token", spaceAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":999999,\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标用户不存在或已删除"));
        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/members")
                        .header("token", spaceAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(4));
        long spaceAdminMemberId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space_member WHERE space_id = ? AND target_type = 'USER' AND target_id = ?",
                Long.class, spaceId, SPACE_ADMIN);
        mockMvc.perform(delete("/admin/kb/work/spaces/" + spaceId + "/members/" + spaceAdminMemberId)
                        .header("token", spaceAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("空间至少保留一名管理员"));

        // 发布文档与草稿：草稿仅创建人、空间 ADMIN 可见，其他空间 EDIT 与 READ 均不可见。
        long publishedId = createDoc(editorA, spaceId, 0L, "PGKB发布文档", "<p>发布</p>", 1);
        long draftId = createDoc(editorA, spaceId, 0L, "PGKB草稿文档", "<p>草稿</p>", 0);
        mockMvc.perform(get("/admin/kb/spaces").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id==" + spaceId + ")].empty",
                        hasItem(false)));
        mockMvc.perform(delete("/admin/kb/spaces/remove/" + spaceId).header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("无法删除")));

        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/tree").header("token", editorB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("PGKB发布文档")))
                .andExpect(jsonPath("$.data[*].title", not(hasItem("PGKB草稿文档"))));
        mockMvc.perform(get("/admin/kb/work/docs/" + draftId).header("token", editorB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(get("/admin/kb/work/docs/" + publishedId).header("token", editorB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("PGKB发布文档"));

        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/tree").header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("PGKB发布文档")))
                .andExpect(jsonPath("$.data[*].title", not(hasItem("PGKB草稿文档"))));
        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/search")
                        .param("keyword", "PGKB")
                        .header("token", reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("PGKB发布文档")))
                .andExpect(jsonPath("$.data[*].title", not(hasItem("PGKB草稿文档"))));

        // 创建人与空间 ADMIN 可见草稿；空间 ADMIN 搜索返回两篇。
        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/tree").header("token", editorA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("PGKB草稿文档")));
        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/tree").header("token", spaceAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("PGKB发布文档")))
                .andExpect(jsonPath("$.data[*].title", hasItem("PGKB草稿文档")));
        mockMvc.perform(get("/admin/kb/work/spaces/" + spaceId + "/search")
                        .param("keyword", "PGKB")
                        .header("token", spaceAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("PGKB发布文档")))
                .andExpect(jsonPath("$.data[*].title", hasItem("PGKB草稿文档")));

        // 归档空间只读：写路径 201「只读」，恢复后可写。
        mockMvc.perform(post("/admin/kb/spaces/" + spaceId + "/status/0").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(0));
        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", editorA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"parentId\":0,\"title\":\"PGKB归档新建\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("只读")));
        mockMvc.perform(post("/admin/kb/spaces/" + spaceId + "/status/1").header("token", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
    }

    @Test
    void folderMoveRecalculatesSubtreeAncestorsAndKeepsDocContentOnPostgres() throws Exception {
        String admin = adminToken();
        String editorA = token(EDITOR_A, "pgkb_eda");
        long spaceId = createSpace("PGKB目录树空间", "ALL_EDIT", admin, SPACE_ADMIN);
        long otherSpaceId = createSpace("PGKB他空间", "ALL_EDIT", admin, SPACE_ADMIN);

        long root = createFolder(editorA, spaceId, 0L, "PGKB根目录");
        long child = createFolder(editorA, spaceId, root, "PGKB子目录");
        long grandchild = createFolder(editorA, spaceId, child, "PGKB孙目录");
        long target = createFolder(editorA, spaceId, 0L, "PGKB目标目录");
        long otherFolder = createFolder(editorA, otherSpaceId, 0L, "PGKB他空间目录");

        // 同空间同名目录允许存在（无唯一约束），两行独立。
        long sameName1 = createFolder(editorA, spaceId, 0L, "PGKB同名目录");
        long sameName2 = createFolder(editorA, spaceId, 0L, "PGKB同名目录");
        assertTrue(sameName1 != sameName2);
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_doc WHERE space_id = ? AND title = 'PGKB同名目录' "
                        + "AND node_type = 'FOLDER' AND is_deleted = 0",
                Integer.class, spaceId));

        // 成环、自身、跨空间、非目录父级边界拒绝。
        mockMvc.perform(put("/admin/kb/work/nodes/" + root + "/move")
                        .header("token", editorA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + root + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("不能将节点移动到自身下"));
        mockMvc.perform(put("/admin/kb/work/nodes/" + root + "/move")
                        .header("token", editorA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + grandchild + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("不能将目录移动到自身或子目录下"));
        mockMvc.perform(put("/admin/kb/work/nodes/" + root + "/move")
                        .header("token", editorA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + otherFolder + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标父节点必须为同空间有效目录"));

        // 子树跨层移动：根目录挂到目标目录下，整棵子树 ancestors 同步重算（PG concat/substring/length）。
        mockMvc.perform(put("/admin/kb/work/nodes/" + root + "/move")
                        .header("token", editorA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + target + ",\"sortNo\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.parentId").value((int) target))
                .andExpect(jsonPath("$.data.ancestors").value(",0," + target + ","));

        String rootPath = ",0," + target + ",";
        String childPath = rootPath + root + ",";
        String grandchildPath = childPath + child + ",";
        assertEquals(rootPath, ancestorsOf(root));
        assertEquals(childPath, ancestorsOf(child));
        assertEquals(grandchildPath, ancestorsOf(grandchild));

        // 再整体搬回顶层：第二次前缀替换后所有子节点路径仍一致。
        mockMvc.perform(put("/admin/kb/work/nodes/" + root + "/move")
                        .header("token", editorA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.ancestors").value(",0,"));
        assertEquals(",0,", ancestorsOf(root));
        assertEquals(",0," + root + ",", ancestorsOf(child));
        assertEquals(",0," + root + "," + child + ",", ancestorsOf(grandchild));

        // 文档移动只改结构列：正文、标题不因移动被回写覆盖。
        long docId = createDoc(editorA, spaceId, root, "PGKB移动文档", "<p>原始正文</p>", 1);
        jdbcTemplate.update("UPDATE kb_doc SET content = '<p>并发编辑后的正文</p>' WHERE id = ?", docId);
        mockMvc.perform(put("/admin/kb/work/nodes/" + docId + "/move")
                        .header("token", editorA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetParentId\":" + target + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.parentId").value((int) target));
        assertEquals(target, jdbcTemplate.queryForObject(
                "SELECT parent_id FROM kb_doc WHERE id = ?", Long.class, docId));
        assertEquals(",0," + target + ",", ancestorsOf(docId));
        assertEquals("PGKB移动文档", jdbcTemplate.queryForObject(
                "SELECT title FROM kb_doc WHERE id = ?", String.class, docId));
        assertEquals("<p>并发编辑后的正文</p>", jdbcTemplate.queryForObject(
                "SELECT content FROM kb_doc WHERE id = ?", String.class, docId));
    }

    @Test
    void singleDocSharePrivateSpaceVisibilityAndTitleSearchOnPostgres() throws Exception {
        String admin = adminToken();
        String spaceAdmin = token(SPACE_ADMIN, "pgkb_admin");
        String editorB = token(EDITOR_B, "pgkb_edb");
        String outsider = token(OUTSIDER, "pgkb_out");

        long privateSpace = createSpace("PGKB私有空间", "PRIVATE", admin, SPACE_ADMIN);
        long sharedFolder = createFolder(spaceAdmin, privateSpace, 0L, "PGKB共享目录");
        long sharedDoc = createDoc(spaceAdmin, privateSpace, sharedFolder, "PGKB_Alpha_接口规范",
                "<p>共享正文</p>", 1);
        long unsharedDoc = createDoc(spaceAdmin, privateSpace, 0L, "PGKB_Other_秘密",
                "<p>私有正文</p>", 1);
        long draftDoc = createDoc(spaceAdmin, privateSpace, 0L, "PGKB_Draft_接口规范",
                "<p>草稿正文</p>", 0);

        // 未分享前：空间外成员看不到私有空间，树/详情/搜索均 205。
        mockMvc.perform(get("/admin/kb/work/spaces").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id==" + privateSpace + ")]").isEmpty());
        mockMvc.perform(get("/admin/kb/work/spaces/" + privateSpace + "/tree").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(get("/admin/kb/work/spaces/" + privateSpace + "/search")
                        .param("keyword", "PGKB")
                        .header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 单篇分享（USER READ）：空间外成员在空间列表看到私有空间，树只给共享文档与其祖先目录。
        MvcResult shared = mockMvc.perform(put("/admin/kb/work/docs/" + sharedDoc + "/members")
                        .header("token", spaceAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + OUTSIDER + ",\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.role").value("READ"))
                .andReturn();
        long sharedMemberId = ((Number) JsonPath.read(
                shared.getResponse().getContentAsString(), "$.data.id")).longValue();

        mockMvc.perform(get("/admin/kb/work/spaces").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id==" + privateSpace + ")].name", hasItem("PGKB私有空间")));
        MvcResult outsiderTree = mockMvc.perform(
                        get("/admin/kb/work/spaces/" + privateSpace + "/tree").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value((int) sharedFolder))
                .andExpect(jsonPath("$.data[0].title").value("PGKB共享目录"))
                .andExpect(jsonPath("$.data[0].children.length()").value(1))
                .andExpect(jsonPath("$.data[0].children[0].id").value((int) sharedDoc))
                .andExpect(jsonPath("$.data[0].children[0].title").value("PGKB_Alpha_接口规范"))
                .andReturn();
        String treeBody = outsiderTree.getResponse().getContentAsString();
        assertFalse(treeBody.contains("PGKB_Other_秘密"));
        assertFalse(treeBody.contains("PGKB_Draft_接口规范"));

        mockMvc.perform(get("/admin/kb/work/docs/" + sharedDoc).header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("PGKB_Alpha_接口规范"))
                .andExpect(jsonPath("$.data.content").value("<p>共享正文</p>"))
                .andExpect(jsonPath("$.data.myRole").value("READ"));
        mockMvc.perform(get("/admin/kb/work/docs/" + unsharedDoc).header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(get("/admin/kb/work/docs/" + draftDoc).header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));

        // 标题搜索：大小写不敏感 + '_' 按字面量转义；草稿/未分享文档不泄露。
        mockMvc.perform(get("/admin/kb/work/spaces/" + privateSpace + "/search")
                        .param("keyword", "pgkb_alpha_接口规范")
                        .header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].title").value("PGKB_Alpha_接口规范"));
        mockMvc.perform(get("/admin/kb/work/spaces/" + privateSpace + "/search")
                        .param("keyword", "pgkb%alpha")
                        .header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));

        // 文档协作者仅支持 READ/EDIT；按部门分享同样走 kb_doc_member 查询。
        mockMvc.perform(put("/admin/kb/work/docs/" + sharedDoc + "/members")
                        .header("token", spaceAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + EDITOR_B + ",\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("文档协作者仅支持 READ 或 EDIT"));
        mockMvc.perform(put("/admin/kb/work/docs/" + unsharedDoc + "/members")
                        .header("token", spaceAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"DEPT\",\"targetId\":" + DEPT_B + ",\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/kb/work/spaces").header("token", editorB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id==" + privateSpace + ")].name", hasItem("PGKB私有空间")));
        MvcResult editorBTree = mockMvc.perform(
                        get("/admin/kb/work/spaces/" + privateSpace + "/tree").header("token", editorB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("PGKB_Other_秘密")))
                .andExpect(jsonPath("$.data[*].title", not(hasItem("PGKB_Alpha_接口规范"))))
                .andExpect(jsonPath("$.data[*].title", not(hasItem("PGKB_Draft_接口规范"))))
                .andReturn();
        assertFalse(editorBTree.getResponse().getContentAsString().contains("PGKB_Draft_接口规范"));

        // 撤销单篇分享：空间外成员立即失去树/详情访问。
        mockMvc.perform(delete("/admin/kb/work/docs/" + sharedDoc + "/members/" + sharedMemberId)
                        .header("token", spaceAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/kb/work/spaces/" + privateSpace + "/tree").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(get("/admin/kb/work/docs/" + sharedDoc).header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205))
                .andExpect(jsonPath("$.message").value("没有操作权限"));
        mockMvc.perform(get("/admin/kb/work/spaces").header("token", outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id==" + privateSpace + ")]").isEmpty());
    }

    @Test
    void pgTrgmExtensionIsAvailableOnPostgresBaseline() {
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_extension WHERE extname = 'pg_trgm'", Integer.class));
        Double similarity = jdbcTemplate.queryForObject(
                "SELECT similarity(?, ?)", Double.class, "lingshu", "lingshu");
        assertNotNull(similarity);
        assertTrue(similarity >= 1.0, "pg_trgm similarity 应可用: " + similarity);
        String trigrams = jdbcTemplate.queryForObject("SELECT show_trgm('lingshu')::text", String.class);
        assertTrue(trigrams.contains("lin"), "pg_trgm show_trgm 应返回三元组: " + trigrams);
    }

    private long createSpace(String name, String visibility, String adminToken, long... adminUserIds)
            throws Exception {
        StringBuilder admins = new StringBuilder();
        for (long id : adminUserIds) {
            if (admins.length() > 0) {
                admins.append(',');
            }
            admins.append(id);
        }
        MvcResult result = mockMvc.perform(post("/admin/kb/spaces/save")
                        .header("token", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"visibility\":\"" + visibility
                                + "\",\"sortNo\":1,\"adminUserIds\":[" + admins + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return ((Number) JsonPath.read(
                result.getResponse().getContentAsString(), "$.data.id")).longValue();
    }

    private ResultActions addSpaceMember(long spaceId, String targetType, long targetId, String role,
                                         String token) throws Exception {
        return mockMvc.perform(put("/admin/kb/work/spaces/" + spaceId + "/members")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetType\":\"" + targetType + "\",\"targetId\":" + targetId
                        + ",\"role\":\"" + role + "\"}"));
    }

    private long createFolder(String token, long spaceId, long parentId, String title) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"parentId\":" + parentId
                                + ",\"title\":\"" + title + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return ((Number) JsonPath.read(
                result.getResponse().getContentAsString(), "$.data.id")).longValue();
    }

    private long createDoc(String token, long spaceId, long parentId, String title, String content,
                           int status) throws Exception {
        MvcResult result = mockMvc.perform(post("/admin/kb/work/docs")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + spaceId + ",\"parentId\":" + parentId
                                + ",\"title\":\"" + title + "\",\"content\":\"" + content
                                + "\",\"status\":" + status + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return ((Number) JsonPath.read(
                result.getResponse().getContentAsString(), "$.data.id")).longValue();
    }

    private String ancestorsOf(long docId) {
        return jdbcTemplate.queryForObject(
                "SELECT ancestors FROM kb_doc WHERE id = ?", String.class, docId);
    }

    private void insertUser(long id, String username, String name, Long deptId) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, dept_id, status, "
                + "is_deleted) VALUES (?, ?, '', ?, ?, 1, 0)", id, username, name, deptId);
    }

    private String adminToken() {
        return PostgresTestFixtures.adminToken(authTokens);
    }

    private String token(long userId, String username) {
        return PostgresTestFixtures.token(authTokens, userId, username);
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM kb_image");
        jdbcTemplate.update("DELETE FROM kb_doc_member");
        jdbcTemplate.update("DELETE FROM kb_doc_version");
        jdbcTemplate.update("DELETE FROM kb_doc");
        jdbcTemplate.update("DELETE FROM kb_space_member");
        jdbcTemplate.update("DELETE FROM kb_space");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id IN (?, ?, ?, ?, ?)",
                SPACE_ADMIN, EDITOR_A, EDITOR_B, READER, OUTSIDER);
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id IN (?, ?)", DEPT_A, DEPT_B);
    }
}
