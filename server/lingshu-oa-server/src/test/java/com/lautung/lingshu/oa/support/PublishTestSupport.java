package com.lautung.lingshu.oa.support;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 合同测试发布辅助（#582，ADR 0095）：可视化版本发布前必须至少一次与当前内容一致的成功模拟，
 * 并确认发布检查列出的全部风险警告。测试用候选申请人/测试数据自动找到一条可成功的模拟，
 * 再按发布检查返回的警告 code 携带确认项发布，避免每个旧合同类重复造模拟输入。
 */
public final class PublishTestSupport {

    private static final List<Long> APPLICANTS = List.of(4L, 2L, 3L, 5L);
    private static final List<Map<String, Object>> TEST_DATA = List.of(
            Map.of(),
            Map.of("amount", "5000.01"),
            Map.of("amount", "4999.99"),
            Map.of("amount", "10000.01"),
            Map.of("totalAmount", "5000.01"),
            Map.of("amount", "5000.01", "totalAmount", "5000.01"),
            Map.of("amount", "5000.01", "phone", "13800138000"));

    private PublishTestSupport() {
    }

    /** 找到一条成功模拟、读取发布检查并确认全部当前警告后发布；成功断言 200。 */
    public static void simulateAndPublish(MockMvc mockMvc,
                                          JdbcTemplate jdbcTemplate,
                                          TestAuthTokens authTokens,
                                          long versionId) throws Exception {
        simulateAndPublish(mockMvc, jdbcTemplate, new ObjectMapper(), authTokens, versionId);
    }

    /** 找到一条成功模拟、读取发布检查并确认全部当前警告后发布；成功断言 200。 */
    public static void simulateAndPublish(MockMvc mockMvc,
                                          JdbcTemplate jdbcTemplate,
                                          ObjectMapper objectMapper,
                                          TestAuthTokens authTokens,
                                          long versionId) throws Exception {
        String token = adminToken(jdbcTemplate, authTokens);
        String source = jdbcTemplate.queryForObject(
                "SELECT process_source FROM oa_process_template WHERE id = ?", String.class, versionId);
        List<String> warnings = List.of();
        if ("VISUAL".equals(source)) {
            boolean simulated = false;
            for (long applicantId : APPLICANTS) {
                for (Map<String, Object> testData : TEST_DATA) {
                    JsonNode response = simulate(mockMvc, objectMapper, token, versionId,
                            applicantId, testData);
                    if (response.path("code").asInt() == 200
                            && response.path("data").path("success").asBoolean(false)) {
                        simulated = true;
                        break;
                    }
                }
                if (simulated) {
                    break;
                }
            }
            if (!simulated) {
                throw new AssertionError("未找到可成功的模拟输入: version=" + versionId);
            }
            warnings = checkWarningCodes(mockMvc, objectMapper, token, versionId);
        }
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("revision", revision == null ? 0 : revision);
        body.put("releaseNote", "合同测试发布");
        if (!warnings.isEmpty()) {
            body.put("confirmedWarnings", warnings);
        }
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    public static List<String> checkWarningCodes(MockMvc mockMvc,
                                                 ObjectMapper objectMapper,
                                                 String token,
                                                 long versionId) throws Exception {
        String body = mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + versionId)
                        .header("token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        List<String> codes = new ArrayList<>();
        for (JsonNode warning : objectMapper.readTree(body).path("data").path("warnings")) {
            String code = warning.path("code").asText("");
            if (!code.isEmpty()) {
                codes.add(code);
            }
        }
        return codes;
    }

    private static JsonNode simulate(MockMvc mockMvc,
                                     ObjectMapper objectMapper,
                                     String token,
                                     long versionId,
                                     long applicantId,
                                     Map<String, Object> testData) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        String response = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    private static String adminToken(JdbcTemplate jdbcTemplate, TestAuthTokens authTokens) {
        Long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(adminId, "admin");
    }
}
