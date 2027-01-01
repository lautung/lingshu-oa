package com.lautung.lingshu.oa.kb;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.kb.service.KbWorkService;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.QueryCountTestConfig;
import com.lautung.lingshu.oa.support.QueryCountTestConfig.QueryCounter;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.kb.KbMemberRequest;
import com.lautung.lingshu.oa.vo.kb.KbMemberVo;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.Timestamp;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #393 知识空间管理与协作者权限矩阵合同测试（ADR 0081 / ADR 0034）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_kb_perm;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({LoginAuthContractTest.InMemoryRedisConfig.class, QueryCountTestConfig.class})
class KbSpaceAndPermissionContractTest {

    private static final long DEPT_A = 3931L;
    private static final long DEPT_B = 3932L;
    private static final long BACKOFFICE_ADMIN = 39310L;
    private static final long SPACE_ADMIN = 39311L;
    private static final long DEPT_A_USER = 39312L;
    private static final long DEPT_B_USER = 39313L;
    private static final long OUTSIDER = 39314L;
    private static final long DELETED_USER = 39315L;
    private static final long ROLE_KB_MGR = 39350L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private KbWorkService workService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private QueryCounter queryCounter;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, is_deleted) "
                + "VALUES (?, 0, ?, ?, 1, 1, 0)", DEPT_A, ",0," + DEPT_A + ",", "T393研发部");
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, is_deleted) "
                + "VALUES (?, 0, ?, ?, 2, 1, 0)", DEPT_B, ",0," + DEPT_B + ",", "T393市场部");

        insertUser(BACKOFFICE_ADMIN, "t393-bo", "后台管理员", DEPT_A, 0);
        insertUser(SPACE_ADMIN, "t393-sa", "空间管理员", DEPT_A, 0);
        insertUser(DEPT_A_USER, "t393-da", "研发成员", DEPT_A, 0);
        insertUser(DEPT_B_USER, "t393-db", "市场成员", DEPT_B, 0);
        insertUser(OUTSIDER, "t393-out", "旁人", null, 0);
        insertUser(DELETED_USER, "t393-del", "已删用户", DEPT_A, 1);

        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (?, 'T393知识空间管理员', 't393_kb_mgr', 0)", ROLE_KB_MGR);
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                ROLE_KB_MGR, BACKOFFICE_ADMIN);
        jdbcTemplate.update(
                "INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) "
                        + "SELECT ?, m.id, 0 FROM sys_menu m WHERE m.is_deleted = 0 "
                        + "AND (m.path IN ('/business', '/business/kb', '/business/kb/spaces') "
                        + "OR m.perms IN ('kb:space:add', 'kb:space:edit', 'kb:space:archive', 'kb:space:remove'))",
                ROLE_KB_MGR);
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
        jdbcTemplate.execute("DELETE FROM sys_role_menu WHERE role_id = " + ROLE_KB_MGR);
        jdbcTemplate.execute("DELETE FROM sys_user_role WHERE role_id = " + ROLE_KB_MGR);
        jdbcTemplate.execute("DELETE FROM sys_role WHERE id = " + ROLE_KB_MGR);
        jdbcTemplate.execute("DELETE FROM sys_user WHERE id IN (39310, 39311, 39312, 39313, 39314, 39315)");
        jdbcTemplate.execute("DELETE FROM sys_dept WHERE id IN (3931, 3932)");
    }

    @Test
    void backofficeSpaceCrudRequiresPermissionsAndRejectsNonEmptyDelete() throws Exception {
        String boToken = authTokens.token(BACKOFFICE_ADMIN, "t393-bo");
        String normalToken = authTokens.token(SPACE_ADMIN, "t393-sa");

        // 无后台菜单权被 205 拦截
        mockMvc.perform(get("/admin/kb/spaces").header("token", normalToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 缺少管理员必选校验 201
        mockMvc.perform(post("/admin/kb/spaces/save")
                        .header("token", boToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"T393空管\",\"visibility\":\"ALL_READ\",\"adminUserIds\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("管理员")));

        // 正常创建空间
        mockMvc.perform(post("/admin/kb/spaces/save")
                        .header("token", boToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"研发百科\",\"description\":\"团队文档\",\"visibility\":\"ALL_READ\",\"sortNo\":1,\"adminUserIds\":[" + SPACE_ADMIN + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.name").value("研发百科"))
                .andExpect(jsonPath("$.data.status").value(1));

        Long spaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = '研发百科' AND is_deleted = 0", Long.class);

        // 编辑
        mockMvc.perform(put("/admin/kb/spaces/update")
                        .header("token", boToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + spaceId + ",\"name\":\"研发百科V2\",\"description\":\"更新\",\"visibility\":\"ALL_EDIT\",\"sortNo\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.name").value("研发百科V2"));

        // 归档与恢复
        mockMvc.perform(post("/admin/kb/spaces/" + spaceId + "/status/2").header("token", boToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("空间状态不合法"));
        mockMvc.perform(post("/admin/kb/spaces/" + spaceId + "/status/0").header("token", boToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(0));
        mockMvc.perform(post("/admin/kb/spaces/" + spaceId + "/status/1").header("token", boToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));

        // 非空空间禁止删除（201）
        jdbcTemplate.update("INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, status, sort_no, created_by, updated_by, is_deleted) "
                + "VALUES (?, 0, ',0,', 'FOLDER', '占位目录', 1, 0, ?, ?, 0)", spaceId, SPACE_ADMIN, SPACE_ADMIN);
        mockMvc.perform(delete("/admin/kb/spaces/remove/" + spaceId).header("token", boToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("无法删除")));

        // 清空后软删成功
        jdbcTemplate.update("UPDATE kb_doc SET is_deleted = 1 WHERE space_id = ?", spaceId);
        mockMvc.perform(delete("/admin/kb/spaces/remove/" + spaceId).header("token", boToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM kb_space WHERE id = ?", Integer.class, spaceId));
    }

    @Test
    void permissionMatrixCoversFourVisibilitiesDeptMemberDocExpandDraftIsolationAndArchivedReadOnly() throws Exception {
        String spaceAdminToken = authTokens.token(SPACE_ADMIN, "t393-sa");
        String deptAToken = authTokens.token(DEPT_A_USER, "t393-da");
        String deptBToken = authTokens.token(DEPT_B_USER, "t393-db");
        String outsiderToken = authTokens.token(OUTSIDER, "t393-out");

        // 1. ALL_READ 空间
        long allReadSpace = insertSpace("全员只读空间", "ALL_READ", SPACE_ADMIN, 1);
        insertSpaceMember(allReadSpace, "USER", SPACE_ADMIN, "ADMIN");
        insertSpaceMember(allReadSpace, "DEPT", DEPT_A, "EDIT");

        // 旁人仅 READ，建目录 205
        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + allReadSpace + ",\"parentId\":0,\"title\":\"无权目录\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 部门 A 成员命中 DEPT=EDIT，可建目录
        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", deptAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + allReadSpace + ",\"parentId\":0,\"title\":\"研发目录\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 空间 ADMIN 无需后台菜单权，直接在办事面管理协作者
        mockMvc.perform(put("/admin/kb/work/spaces/" + allReadSpace + "/members")
                        .header("token", spaceAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + DELETED_USER + ",\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("不存在或已删除")));

        // 防止删空最后一名 ADMIN
        Long lastAdminMemberId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space_member WHERE space_id = ? AND target_id = ?",
                Long.class, allReadSpace, SPACE_ADMIN);
        mockMvc.perform(delete("/admin/kb/work/spaces/" + allReadSpace + "/members/" + lastAdminMemberId)
                        .header("token", spaceAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("至少保留一名管理员")));

        // 2. RESTRICTED 空间 + 草稿隔离 + kb_doc_member 只扩权不收窄
        long restrictedSpace = insertSpace("受限空间", "RESTRICTED", SPACE_ADMIN, 1);
        insertSpaceMember(restrictedSpace, "USER", SPACE_ADMIN, "ADMIN");
        insertSpaceMember(restrictedSpace, "DEPT", DEPT_A, "READ");
        long draftDoc = insertDoc(restrictedSpace, 0L, ",0,", "DOC", "未发布草稿", 0, SPACE_ADMIN);
        long pubDoc = insertDoc(restrictedSpace, 0L, ",0,", "DOC", "已发布文档", 1, SPACE_ADMIN);

        // 旁人不可见受限空间树（205）
        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpace + "/tree")
                        .header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 部门 A 成员（READ）只看到已发布文档，看不到草稿
        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpace + "/tree")
                        .header("token", deptAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[*].title", hasItem("已发布文档")))
                .andExpect(jsonPath("$.data[*].title", not(hasItem("未发布草稿"))));

        // 文档协作者禁止授 ADMIN（201）
        mockMvc.perform(put("/admin/kb/work/docs/" + draftDoc + "/members")
                        .header("token", spaceAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + DEPT_A_USER + ",\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("READ 或 EDIT")));

        // 显式授草稿 EDIT 给研发成员后：草稿可见且可编辑（扩权生效）
        mockMvc.perform(put("/admin/kb/work/docs/" + draftDoc + "/members")
                        .header("token", spaceAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + DEPT_A_USER + ",\"role\":\"EDIT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/kb/work/spaces/" + restrictedSpace + "/tree")
                        .header("token", deptAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[?(@.id==" + draftDoc + ")].canEdit", hasItem(true)));

        // 3. PRIVATE 空间：单篇文档分享给市场成员（DEPT_B）
        long privateSpace = insertSpace("私有空间", "PRIVATE", SPACE_ADMIN, 1);
        insertSpaceMember(privateSpace, "USER", SPACE_ADMIN, "ADMIN");
        long sharedPrivateDoc = insertDoc(privateSpace, 0L, ",0,", "DOC", "私有空间分享文档", 1, SPACE_ADMIN);
        insertDoc(privateSpace, 0L, ",0,", "DOC", "私有空间未分享文档", 1, SPACE_ADMIN);
        mockMvc.perform(put("/admin/kb/work/docs/" + sharedPrivateDoc + "/members")
                        .header("token", spaceAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"DEPT\",\"targetId\":" + DEPT_B + ",\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 市场成员在空间列表能看到私有空间，树中仅看到被分享的那一篇
        mockMvc.perform(get("/admin/kb/work/spaces").header("token", deptBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id==" + privateSpace + ")].name", hasItem("私有空间")));
        mockMvc.perform(get("/admin/kb/work/spaces/" + privateSpace + "/tree").header("token", deptBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].title", hasItem("私有空间分享文档")))
                .andExpect(jsonPath("$.data[*].title", not(hasItem("私有空间未分享文档"))));

        // 4. ALL_EDIT 空间归档后降级为只读：可读但拦截写
        long allEditSpace = insertSpace("全员编辑归档空间", "ALL_EDIT", SPACE_ADMIN, 0);
        insertSpaceMember(allEditSpace, "USER", SPACE_ADMIN, "ADMIN");
        insertDoc(allEditSpace, 0L, ",0,", "DOC", "归档文档", 1, SPACE_ADMIN);

        mockMvc.perform(get("/admin/kb/work/spaces/" + allEditSpace + "/tree").header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].canEdit").value(false));

        mockMvc.perform(post("/admin/kb/work/folders")
                        .header("token", spaceAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spaceId\":" + allEditSpace + ",\"parentId\":0,\"title\":\"归档新建\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(containsString("只读")));
    }

    @Test
    void clearingSpaceDescriptionPersistsNullAndRefreshesUpdateTime() throws Exception {
        String boToken = authTokens.token(BACKOFFICE_ADMIN, "t393-bo");
        mockMvc.perform(post("/admin/kb/spaces/save")
                        .header("token", boToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"可清空简介空间\",\"description\":\"待清空简介\","
                                + "\"visibility\":\"ALL_READ\",\"adminUserIds\":[" + SPACE_ADMIN + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Long spaceId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = '可清空简介空间' AND is_deleted = 0", Long.class);
        Timestamp oldTime = Timestamp.valueOf("2000-01-01 00:00:00");
        jdbcTemplate.update("UPDATE kb_space SET update_time = ? WHERE id = ?", oldTime, spaceId);

        mockMvc.perform(put("/admin/kb/spaces/update")
                        .header("token", boToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + spaceId + ",\"name\":\"可清空简介空间\","
                                + "\"description\":\"\",\"visibility\":\"ALL_READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.description").value((Object) null));

        assertNull(jdbcTemplate.queryForObject(
                "SELECT description FROM kb_space WHERE id = ?", String.class, spaceId));
        Timestamp refreshed = jdbcTemplate.queryForObject(
                "SELECT update_time FROM kb_space WHERE id = ?", Timestamp.class, spaceId);
        assertNotNull(refreshed);
        assertTrue(refreshed.after(oldTime), "wrapper 更新必须刷新 update_time");

        MvcResult listRes = mockMvc.perform(get("/admin/kb/spaces").header("token", boToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        List<Object> descriptions = JsonPath.read(
                listRes.getResponse().getContentAsString(),
                "$.data[?(@.id==" + spaceId + ")].description");
        assertEquals(1, descriptions.size());
        assertNull(descriptions.get(0), "刷新列表后空间简介必须保持为空");
    }

    @Test
    void invalidSpaceAndMemberPayloadsAreRejectedAtValidationBoundary() throws Exception {
        String boToken = authTokens.token(BACKOFFICE_ADMIN, "t393-bo");
        String normalToken = authTokens.token(SPACE_ADMIN, "t393-sa");
        String outsiderToken = authTokens.token(OUTSIDER, "t393-out");

        // 无后台菜单权的用户提交非法可见范围：@Valid 先于 @BackofficeCheck 拒绝（201 而非 205）。
        mockMvc.perform(post("/admin/kb/spaces/save")
                        .header("token", normalToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"非法可见范围\",\"visibility\":\"PUBLIC\","
                                + "\"adminUserIds\":[" + SPACE_ADMIN + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("空间可见范围不合法"));

        mockMvc.perform(put("/admin/kb/spaces/update")
                        .header("token", normalToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"非法可见范围\",\"visibility\":\"PUBLIC\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("空间可见范围不合法"));

        mockMvc.perform(post("/admin/kb/spaces/save")
                        .header("token", boToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"空管理员元素\",\"visibility\":\"ALL_READ\","
                                + "\"adminUserIds\":[null]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("管理员用户标识不能为空"));

        mockMvc.perform(post("/admin/kb/spaces/save")
                        .header("token", boToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"非正管理员\",\"visibility\":\"ALL_READ\","
                                + "\"adminUserIds\":[0]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("管理员用户标识不合法"));

        StringBuilder admins = new StringBuilder();
        for (int i = 1; i <= 101; i++) {
            if (i > 1) {
                admins.append(',');
            }
            admins.append(i);
        }
        mockMvc.perform(post("/admin/kb/spaces/save")
                        .header("token", boToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"过多管理员\",\"visibility\":\"ALL_READ\","
                                + "\"adminUserIds\":[" + admins + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("空间管理员不能超过 100 人"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_space WHERE name IN ('非法可见范围','空管理员元素','非正管理员','过多管理员')",
                Integer.class));

        // 协作者 DTO 约束同样先于权限/拿锁：无空间角色的用户提交非法类型/角色仍得 201 校验文案。
        long spaceId = insertSpace("T393校验边界空间", "RESTRICTED", SPACE_ADMIN, 1);
        insertSpaceMember(spaceId, "USER", SPACE_ADMIN, "ADMIN");
        long docId = insertDoc(spaceId, 0L, ",0,", "DOC", "边界文档", 1, SPACE_ADMIN);

        mockMvc.perform(put("/admin/kb/work/spaces/" + spaceId + "/members")
                        .header("token", outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"ROLE\",\"targetId\":" + DEPT_A_USER
                                + ",\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("协作者目标类型不合法"));

        mockMvc.perform(put("/admin/kb/work/docs/" + docId + "/members")
                        .header("token", outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":" + DEPT_A_USER
                                + ",\"role\":\"OWNER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("协作者角色不合法"));

        mockMvc.perform(put("/admin/kb/work/spaces/" + spaceId + "/members")
                        .header("token", normalToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"USER\",\"targetId\":0,\"role\":\"READ\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("目标 id 不合法"));
    }

    @Test
    void docMemberWritesBlockOnSpaceRowLockWithForUpdate() throws Exception {
        long spaceId = insertSpace("T393协作者锁空间", "RESTRICTED", SPACE_ADMIN, 1);
        insertSpaceMember(spaceId, "USER", SPACE_ADMIN, "ADMIN");
        long docId = insertDoc(spaceId, 0L, ",0,", "DOC", "协作者锁文档", 1, SPACE_ADMIN);

        KbMemberRequest add = new KbMemberRequest();
        add.setTargetType("USER");
        add.setTargetId(DEPT_A_USER);
        add.setRole("READ");
        KbMemberVo added = ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "kb_space", spaceId, "upsertDocMember",
                () -> workService.upsertDocMember(SPACE_ADMIN, docId, add));
        assertEquals(DEPT_A_USER, added.getTargetId());
        long memberId = added.getId();

        ConcurrencyContractSupport.runUnderRowLock(
                jdbcTemplate, transactionManager, "kb_space", spaceId, "removeDocMember",
                () -> {
                    workService.removeDocMember(SPACE_ADMIN, docId, memberId);
                    return null;
                });
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_doc_member WHERE doc_id = ?", Integer.class, docId));
    }

    @Test
    void concurrentDocMemberUpsertsKeepSingleRowWithoutDuplicateKeyError() throws Exception {
        long spaceId = insertSpace("T393协作者并发空间", "RESTRICTED", SPACE_ADMIN, 1);
        insertSpaceMember(spaceId, "USER", SPACE_ADMIN, "ADMIN");
        long docId = insertDoc(spaceId, 0L, ",0,", "DOC", "协作者并发文档", 1, SPACE_ADMIN);

        KbMemberRequest read = new KbMemberRequest();
        read.setTargetType("USER");
        read.setTargetId(DEPT_A_USER);
        read.setRole("READ");
        KbMemberRequest edit = new KbMemberRequest();
        edit.setTargetType("USER");
        edit.setTargetId(DEPT_A_USER);
        edit.setRole("EDIT");

        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(List.of(
                () -> workService.upsertDocMember(SPACE_ADMIN, docId, read),
                () -> workService.upsertDocMember(SPACE_ADMIN, docId, edit)));

        for (Throwable error : errors) {
            assertNull(error, "并发文档协作者 upsert 必须串行成功: " + error);
        }
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_doc_member WHERE doc_id = ? AND target_type = 'USER' AND target_id = ?",
                Integer.class, docId, DEPT_A_USER));
        String role = jdbcTemplate.queryForObject(
                "SELECT role FROM kb_doc_member WHERE doc_id = ? AND target_type = 'USER' AND target_id = ?",
                String.class, docId, DEPT_A_USER);
        assertTrue("READ".equals(role) || "EDIT".equals(role), "最终角色应是并发请求之一: " + role);
    }

    /**
     * 空间列表批量统计空空间（#507，中 60）：管理列表的 {@code empty} 标志必须由一次
     * {@code GROUP BY space_id} 计数填出，SQL 准备次数不随空间数增长，结果仍逐个准确。
     */
    @Test
    void spaceListLoadsDocCountsInOneBatchQuery() throws Exception {
        String boToken = authTokens.token(BACKOFFICE_ADMIN, "t393-bo");
        long firstSpace = insertSpace("T393计数空间一", "ALL_READ", SPACE_ADMIN, 1);
        insertSpaceMember(firstSpace, "USER", SPACE_ADMIN, "ADMIN");
        insertDoc(firstSpace, 0L, ",0,", "DOC", "计数文档", 1, SPACE_ADMIN);

        // 预热一次请求，避免首次请求初始化噪声混入对比。
        mockMvc.perform(get("/admin/kb/spaces").header("token", boToken))
                .andExpect(jsonPath("$.code").value(200));
        queryCounter.reset();
        mockMvc.perform(get("/admin/kb/spaces").header("token", boToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[?(@.id==" + firstSpace + ")].empty", hasItem(false)));
        int oneSpaceStatements = queryCounter.count();

        long secondSpace = insertSpace("T393计数空间二", "ALL_READ", SPACE_ADMIN, 1);
        long thirdSpace = insertSpace("T393计数空间三", "ALL_READ", SPACE_ADMIN, 1);
        insertDoc(thirdSpace, 0L, ",0,", "FOLDER", "计数目录", 1, SPACE_ADMIN);

        queryCounter.reset();
        mockMvc.perform(get("/admin/kb/spaces").header("token", boToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(3)))
                .andExpect(jsonPath("$.data[?(@.id==" + firstSpace + ")].empty", hasItem(false)))
                .andExpect(jsonPath("$.data[?(@.id==" + secondSpace + ")].empty", hasItem(true)))
                .andExpect(jsonPath("$.data[?(@.id==" + thirdSpace + ")].empty", hasItem(false)));
        int threeSpaceStatements = queryCounter.count();

        assertEquals(oneSpaceStatements, threeSpaceStatements,
                "空间列表应一次批量统计文档数，SQL 准备次数不随空间数增长");
    }

    /**
     * 可见空间列表批量加载协作者（#507，低 229b/c）：四档可见性与原始 myRole 语义不变，
     * 但 {@code kb_space_member} 一次查回，SQL 准备次数不随空间数增长。
     */
    @Test
    void visibleSpaceListLoadsMembersInOneBatchQuery() throws Exception {
        String deptAToken = authTokens.token(DEPT_A_USER, "t393-da");
        long firstSpace = insertSpace("T393可见空间一", "RESTRICTED", SPACE_ADMIN, 1);
        insertSpaceMember(firstSpace, "USER", SPACE_ADMIN, "ADMIN");
        insertSpaceMember(firstSpace, "DEPT", DEPT_A, "READ");

        // 预热一次请求，避免首次请求初始化噪声混入对比。
        mockMvc.perform(get("/admin/kb/work/spaces").header("token", deptAToken))
                .andExpect(jsonPath("$.code").value(200));
        queryCounter.reset();
        mockMvc.perform(get("/admin/kb/work/spaces").header("token", deptAToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].myRole").value("READ"));
        int oneSpaceStatements = queryCounter.count();

        long secondSpace = insertSpace("T393可见空间二", "RESTRICTED", SPACE_ADMIN, 1);
        insertSpaceMember(secondSpace, "USER", DEPT_A_USER, "ADMIN");
        long archivedSpace = insertSpace("T393可见归档空间", "ALL_EDIT", SPACE_ADMIN, 0);
        insertSpaceMember(archivedSpace, "DEPT", DEPT_A, "ADMIN");

        queryCounter.reset();
        mockMvc.perform(get("/admin/kb/work/spaces").header("token", deptAToken))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(3)))
                .andExpect(jsonPath("$.data[?(@.id==" + firstSpace + ")].myRole", hasItem("READ")))
                .andExpect(jsonPath("$.data[?(@.id==" + secondSpace + ")].myRole", hasItem("ADMIN")))
                .andExpect(jsonPath("$.data[?(@.id==" + archivedSpace + ")].myRole", hasItem("ADMIN")))
                .andExpect(jsonPath("$.data[?(@.id==" + archivedSpace + ")].status", hasItem(0)));
        int threeSpaceStatements = queryCounter.count();

        assertEquals(oneSpaceStatements, threeSpaceStatements,
                "可见空间列表应一次批量加载协作者，SQL 准备次数不随空间数增长");
    }

    private void insertUser(long id, String username, String name, Long deptId, int isDeleted) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, dept_id, status, is_deleted) "
                + "VALUES (?, ?, 'pwd', ?, ?, 1, ?)", id, username, name, deptId, isDeleted);
    }

    private long insertSpace(String name, String visibility, long ownerId, int status) {
        jdbcTemplate.update("INSERT INTO kb_space (name, visibility, owner_id, status, sort_no, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0, 0)", name, visibility, ownerId, status);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM kb_space WHERE name = ? AND is_deleted = 0", Long.class, name);
    }

    private void insertSpaceMember(long spaceId, String targetType, long targetId, String role) {
        jdbcTemplate.update("INSERT INTO kb_space_member (space_id, target_type, target_id, role) "
                + "VALUES (?, ?, ?, ?)", spaceId, targetType, targetId, role);
    }

    private long insertDoc(long spaceId, long parentId, String ancestors, String nodeType,
                           String title, int status, long createdBy) {
        jdbcTemplate.update("INSERT INTO kb_doc (space_id, parent_id, ancestors, node_type, title, status, sort_no, created_by, updated_by, is_deleted) "
                + "VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?, 0)",
                spaceId, parentId, ancestors, nodeType, title, status, createdBy, createdBy);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM kb_doc WHERE space_id = ? AND title = ? AND is_deleted = 0",
                Long.class, spaceId, title);
    }
}
