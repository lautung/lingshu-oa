package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublication;
import com.lautung.lingshu.oa.process.mapper.OaProcessMapper;
import com.lautung.lingshu.oa.process.mapper.OaProcessTemplatePublicationMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.util.Date;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 公共字段由应用填（ADR 0031）。
 *
 * <p>测试 schema 里 {@code create_time} / {@code update_time} 没有数据库默认值，所以断言通过
 * 就说明值来自 {@code CommonFieldsMetaObjectHandler}，而不是数据库时钟。
 */
@SpringBootTest
@ActiveProfiles("test")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
class CommonFieldsFillContractTest {

    @Autowired
    private OaProcessMapper processMapper;

    @Autowired
    private OaProcessTemplatePublicationMapper publicationMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void insertFillsBothCommonFieldsBeforeTheRowIsReadable() {
        Process process = insertProcess("公共字段插入");

        assertNotNull(process.getCreateTime(), "插入后 create_time 必须由应用写入，不能留空");
        assertNotNull(process.getUpdateTime(), "插入后 update_time 必须由应用写入，不能留空");
        assertEquals(process.getCreateTime(), process.getUpdateTime(),
                "同一次插入的两个公共字段取同一个时刻");

        Process stored = processMapper.selectById(process.getId());
        assertNotNull(stored.getCreateTime());
        assertNotNull(stored.getUpdateTime());
    }

    @Test
    void updateFillsUpdateTimeWhenTheSubmittedEntityLeavesItEmpty() {
        Process process = insertProcess("公共字段更新");
        Timestamp old = Timestamp.valueOf("2000-01-01 00:00:00");
        jdbcTemplate.update("UPDATE oa_process SET create_time = ?, update_time = ? WHERE id = ?",
                old, old, process.getId());

        Process patch = new Process();
        patch.setId(process.getId());
        patch.setTitle("公共字段更新后");
        processMapper.updateById(patch);

        Process stored = processMapper.selectById(process.getId());
        assertEquals("公共字段更新后", stored.getTitle());
        assertEquals(old.getTime(), stored.getCreateTime().getTime(), "更新不得改写 create_time");
        assertNotNull(stored.getUpdateTime());
        assertTrue(stored.getUpdateTime().after(old), "更新后 update_time 由 handler 刷新并晚于旧值");
    }

    @AfterEach
    void cleanFixtures() {
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_definition_key = 'pubFill'");
        jdbcTemplate.update("DELETE FROM oa_process WHERE title LIKE '公共字段%'");
    }

    @Test
    void logicalDeleteStillWritesTheRow() {
        Process process = insertProcess("公共字段删除");

        processMapper.deleteById(process.getId());

        assertNull(processMapper.selectById(process.getId()), "逻辑删除后按 id 读不到");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM oa_process WHERE id = ?", Integer.class, process.getId()),
                "删除写的是逻辑标记，行还在");
    }

    @Test
    void publicationInsertAndUpdateFillCreateAndUpdateTime() {
        ProcessTemplatePublication publication = new ProcessTemplatePublication();
        publication.setProcessTemplateId(99L);
        publication.setArtifactPath("processes/sha256/pub-fill.zip");
        publication.setArtifactSha256("a".repeat(64));
        publication.setProcessDefinitionKey("pubFill");
        publication.setDeploymentId("dep-fill");
        publication.setProcessDefinitionId("def-fill");
        publicationMapper.insert(publication);

        assertNotNull(publication.getCreateTime(), "插入后 createTime 必须由 handler 填充");
        assertNotNull(publication.getUpdateTime(), "插入后 updateTime 必须由 handler 填充");
        assertEquals(publication.getCreateTime(), publication.getUpdateTime(),
                "同一次插入的 createTime 与 updateTime 应取同一个应用时刻");

        Date created = publication.getCreateTime();
        ProcessTemplatePublication patch = new ProcessTemplatePublication();
        patch.setId(publication.getId());
        patch.setDeploymentId("dep-fill-2");
        publicationMapper.updateById(patch);

        assertNotNull(patch.getUpdateTime(), "更新后 updateTime 必须由 handler 填充");
        assertFalse(patch.getUpdateTime().before(created), "更新后 updateTime 不得早于 createTime");
        ProcessTemplatePublication stored = publicationMapper.selectById(publication.getId());
        assertEquals("dep-fill-2", stored.getDeploymentId());
        assertEquals(created, stored.getCreateTime(), "更新不得改写 create_time");
        assertNotNull(stored.getUpdateTime());
    }

    @Test
    void baseEntityParamIsIgnoredByJacksonSerialization() {
        Process process = new Process();
        process.setId(12L);
        process.setTitle("审批序列化");
        process.setParam(Map.of("secret", "hidden"));

        String json = objectMapper.writeValueAsString(process);
        assertFalse(json.contains("\"param\""), "BaseEntity.param 不得序列化进 JSON: " + json);

        Process deserialized = objectMapper.readValue(
                "{\"id\":12,\"title\":\"审批序列化\",\"param\":{\"injected\":true}}", Process.class);
        assertTrue(deserialized.getParam().isEmpty(), "反序列化不得接收外部 param 字段");
    }

    private Process insertProcess(String title) {
        Process process = new Process();
        process.setProcessCode(String.valueOf(System.currentTimeMillis()));
        process.setUserId(1L);
        process.setTitle(title);
        process.setStatus(1);
        processMapper.insert(process);
        return process;
    }
}
