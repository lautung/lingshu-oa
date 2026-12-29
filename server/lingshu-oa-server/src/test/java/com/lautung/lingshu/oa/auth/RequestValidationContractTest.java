package com.lautung.lingshu.oa.auth;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 参数校验的 HTTP 契约（ADR 0033）：必填为空是明确的业务失败（HTTP 200 + code 201 + 中文消息），
 * 不是 403、也不是泛化的「执行全局异常处理」。登录在过滤器里校验，用例在
 * {@link LoginAuthContractTest}；容器级 404/405 的语义见 {@link HttpErrorSemanticsContractTest}。
 *
 * <p>配置类写请求体的 DTO 顺序契约见 ADR 0034：认证（过滤器）先于校验，校验先于配置 gate。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_request_validation;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql("/auth-contract-schema.sql")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
public class RequestValidationContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    public void startUpWithoutTemplateIdReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板不能为空"));
    }

    @Test
    public void startUpWithMalformedFormValuesIsRejected() throws Exception {
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processTemplateId\":1,\"formValues\":\"{not-json\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("表单内容格式无效"));
    }

    @Test
    public void approveWithoutProcessIdReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"task-1\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批标识不能为空"));
    }

    @Test
    public void approveWithoutTaskIdReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processId\":1,\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("待办任务标识不能为空"));
    }

    @Test
    public void approveWithoutStatusReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processId\":1,\"taskId\":\"task-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批状态不能为空"));
    }

    @Test
    public void approveWithAnOutOfRangeStatusIsRejected() throws Exception {
        // status 非法在成员资格判定之前拒绝（校验先于授权，ADR 0034）：不带真实待办也应得到 201。
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processId\":1,\"taskId\":\"task-1\",\"status\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批状态只能为 1（通过）或 -1（拒绝）"));
    }

    @Test
    public void attachmentUploadWithoutFileNameReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sizeBytes\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("附件文件名不能为空"));
    }

    @Test
    public void attachmentUploadWithoutSizeReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"a.txt\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("附件大小不能为空"));
    }

    @Test
    public void attachmentUploadWithBlankFileNameReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"  \",\"sizeBytes\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("附件文件名不能为空"));
    }

    @Test
    public void attachmentUploadWithTooLongFileNameReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"" + "a".repeat(513) + "\",\"sizeBytes\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("附件文件名过长"));
    }

    @Test
    public void attachmentUploadWithNonPositiveSizeReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"a.txt\",\"sizeBytes\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("附件大小必须大于 0"));
    }

    @Test
    public void multipleMissingFieldsAreJoinedInFieldOrder() throws Exception {
        mockMvc.perform(post("/admin/attachments/uploads")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("附件文件名不能为空；附件大小不能为空"));
    }

    @Test
    public void aMissingBodyIsReportedAsAnUnreadableRequest() throws Exception {
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请求体格式无效"));
    }

    @Test
    public void malformedJsonIsReportedAsAnUnreadableRequest() throws Exception {
        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("请求体格式无效"));
    }

    @Test
    public void authenticationIsRejectedBeforeValidationRuns() throws Exception {
        mockMvc.perform(post("/admin/process/startUp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    public void authenticationIsRejectedBeforeConfigurationValidationRuns() throws Exception {
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(208));
    }

    @Test
    public void configurationValidationRunsBeforeTheGrantGate() throws Exception {
        // 这个库里 admin 没有任何角色授予行：能拿到 201 而不是 205，就说明校验在配置 gate 之前（ADR 0034）。
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单名称不能为空；路由地址不能为空；上级菜单不能为空；菜单类型不能为空"));
    }

    @Test
    public void menuSaveWithAnOutOfRangeTypeIsRejected() throws Exception {
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":1,\"name\":\"异常菜单\",\"type\":5,\"path\":\"odd\",\"component\":\"system/sysUser/list\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单类型只能为 0、1 或 2"));
    }

    @Test
    public void menuSavePageWithoutComponentIsRejected() throws Exception {
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":1,\"name\":\"无组件页\",\"type\":1,\"path\":\"barePage\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("类型为菜单时组件路径不能为空"));
    }

    @Test
    public void menuSaveWithOnlyTypeJoinsTheComponentMessageInFieldOrder() throws Exception {
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(
                        "菜单名称不能为空；类型为菜单时组件路径不能为空；路由地址不能为空；上级菜单不能为空"));
    }

    @Test
    public void menuUpdateWithABlankedComponentIsRejected() throws Exception {
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"type\":1,\"component\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("类型为菜单时组件路径不能为空"));
    }

    @Test
    public void menuUpdateWithOverLengthNameIsRejected() throws Exception {
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"" + "菜".repeat(51) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单名称过长"));
    }

    @Test
    public void menuUpdateWithAnOutOfRangeTypeIsRejected() throws Exception {
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"type\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单类型只能为 0、1 或 2"));
    }

    @Test
    public void menuSaveAndUpdateRejectOutOfRangeStatus() throws Exception {
        String token = adminToken();
        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":1,\"name\":\"异常状态菜单\",\"type\":0,\"path\":\"odd\",\"status\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("状态只能为 0 或 1"));

        mockMvc.perform(post("/admin/system/sysMenu/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":1,\"name\":\"异常状态菜单\",\"type\":0,\"path\":\"odd\",\"status\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("状态只能为 0 或 1"));

        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"status\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("状态只能为 0 或 1"));

        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"status\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("状态只能为 0 或 1"));
    }

    @Test
    public void sysUserSaveWithoutCredentialsReturnsTheValidationMessages() throws Exception {
        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("姓名不能为空；密码不能为空；用户名不能为空"));
    }

    @Test
    public void sysUserSaveWithABlankPasswordIsRejected() throws Exception {
        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-user\",\"password\":\"  \",\"name\":\"新用户\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("密码不能为空"));

        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-user\",\"password\":\"      \",\"name\":\"新用户\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("密码不能为空"));
    }

    @Test
    public void sysUserSaveAndUpdateRejectShortOrOverLengthPasswordAndBlankUpdatePassword() throws Exception {
        String token = adminToken();
        String plainUserToken = loginToken("user");

        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-user\",\"password\":\"12345\",\"name\":\"新用户\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("密码长度必须在 6 到 100 位之间"));

        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"new-user\",\"password\":\"" + "a".repeat(101) + "\",\"name\":\"新用户\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("密码长度必须在 6 到 100 位之间"));

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"password\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("密码不能为空"));

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"password\":\"      \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("密码不能为空"));

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"password\":\"12345\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("密码长度必须在 6 到 100 位之间"));

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"password\":\"" + "a".repeat(101) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("密码长度必须在 6 到 100 位之间"));

        // 省略 password（null）表示不改密，通过 @Valid 进入 gate（205）。
        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"改名\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    @Test
    public void sysUserUpdateWithoutIdReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"renamed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("用户标识不能为空"));
    }

    @Test
    public void sysUserSaveWithOverLengthNameAndUsernameIsRejected() throws Exception {
        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + "a".repeat(21) + "\",\"password\":\"111111\","
                                + "\"name\":\"" + "名".repeat(21) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("姓名过长；用户名过长"));
    }

    @Test
    public void sysUserSaveAndUpdateRejectOutOfRangeStatus() throws Exception {
        String token = adminToken();
        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bad-status\",\"password\":\"111111\",\"name\":\"坏状态\",\"status\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("状态只能为 0 或 1"));

        mockMvc.perform(post("/admin/system/sysUser/save")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bad-status-neg\",\"password\":\"111111\",\"name\":\"坏状态\",\"status\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("状态只能为 0 或 1"));

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"status\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("状态只能为 0 或 1"));

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"status\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("状态只能为 0 或 1"));
    }

    @Test
    public void sysRoleSaveWithoutNameOrCodeReturnsTheValidationMessages() throws Exception {
        mockMvc.perform(post("/admin/system/sysRole/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("角色编码不能为空；角色名称不能为空"));
    }

    @Test
    public void sysRoleSaveWithOverLengthNameAndCodeIsRejected() throws Exception {
        mockMvc.perform(post("/admin/system/sysRole/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleName\":\"" + "角".repeat(21) + "\","
                                + "\"roleCode\":\"" + "c".repeat(21) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("角色编码过长；角色名称过长"));
    }

    @Test
    public void roleAssignWithoutUserReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/system/sysRole/doAssign")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleIdList\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("用户标识不能为空"));
    }

    @Test
    public void menuAssignWithoutRoleReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/system/sysMenu/doAssign")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"menuIdList\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("角色标识不能为空"));
    }

    @Test
    public void processTypeSaveWithoutNameReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(post("/admin/process/processType/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批类型名称不能为空"));
    }

    @Test
    public void processTypeSaveWithTooLongNameIsRejected() throws Exception {
        mockMvc.perform(post("/admin/process/processType/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + "型".repeat(51) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批类型名称过长"));
    }

    @Test
    public void processTemplateSaveWithoutNameOrTypeReturnsTheValidationMessages() throws Exception {
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板名称不能为空；审批类型不能为空"));
    }

    @Test
    public void processTemplateUpdateWithoutIdReturnsTheValidationMessage() throws Exception {
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"请假\",\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板标识不能为空"));
    }

    @Test
    public void processTemplateSaveWithTooLongNameIsRejected() throws Exception {
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + "模".repeat(51) + "\",\"processTypeId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板名称过长"));
    }

    @Test
    public void configurationUpdateDtosRejectBlankRequiredFieldsWhileAllowingOptionalEmptyFields() throws Exception {
        String token = adminToken();
        String plainUserToken = loginToken("user");

        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"username\":\"   \",\"name\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("姓名不能为空；用户名不能为空"));

        // phone 属于可选列，允许显式传空串（走过 @Valid 进入 gate → 无权限用户得 205）。
        mockMvc.perform(put("/admin/system/sysUser/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"phone\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("菜单名称不能为空"));

        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"type\":1,\"path\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("路由地址不能为空"));

        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"type\":0,\"path\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("路由地址不能为空"));

        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"path\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("路由地址不能为空"));

        // 省略 type 的按钮局部更新允许送 path=""（过 @Valid 后进入门禁/服务按旧行类型裁决）。
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"按钮改名\",\"path\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        // 按钮更新（type=2）允许前端发送 path="" 与 component=""（经 @Valid 进入 gate → 205）。
        mockMvc.perform(put("/admin/system/sysMenu/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"type\":2,\"path\":\"\",\"component\":\"\",\"perms\":\"system:user:edit\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(put("/admin/system/sysDept/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("部门名称不能为空"));

        mockMvc.perform(put("/admin/system/sysRole/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"roleName\":\"   \",\"roleCode\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("角色编码不能为空；角色名称不能为空"));

        mockMvc.perform(put("/admin/system/sysPost/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"postCode\":\"   \",\"name\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("岗位名称不能为空；岗位编码不能为空"));

        mockMvc.perform(put("/admin/attendance/group/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("考勤组名称不能为空"));

        mockMvc.perform(put("/admin/attendance/holiday/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("节假日名称不能为空"));

        mockMvc.perform(put("/admin/process/processType/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批类型名称不能为空"));

        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"revision\":0,\"name\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批模板名称不能为空"));

        mockMvc.perform(put("/admin/system/config/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"configKey\":\"   \",\"configName\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("参数键不能为空；参数名称不能为空"));

        mockMvc.perform(put("/admin/system/config/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"configValue\":\"\",\"remark\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(put("/admin/system/dict/type/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"dictName\":\"   \",\"dictType\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("字典名称不能为空；字典类型不能为空"));

        mockMvc.perform(put("/admin/system/dict/type/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"remark\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(put("/admin/system/dict/data/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"dictType\":\"   \",\"dictLabel\":\"\",\"dictValue\":\"  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("字典标签不能为空；字典类型不能为空；字典值不能为空"));

        mockMvc.perform(put("/admin/system/dict/data/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"remark\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));
    }

    @Test
    public void attendanceRepairSaveValidatesBeforeGate() throws Exception {
        // user 无考勤权限：必须先被 @Valid 拦成 201，不能落入 @BackofficeCheck 205（#493）。
        String plainUserToken = loginToken("user");

        mockMvc.perform(post("/admin/attendance/repair/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("至少补一个槽位；补卡日期不能为空；成员不能为空"));

        mockMvc.perform(post("/admin/attendance/repair/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":1,\"repairDate\":\"2026-03-06\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("至少补一个槽位"));

        mockMvc.perform(post("/admin/attendance/repair/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":1,\"repairDate\":\"2026-03-06\","
                                + "\"clockInTime\":\"18:00:00\",\"clockOutTime\":\"09:00:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("上班时间必须早于下班时间"));
    }

    @Test
    public void attendanceLeaveTypeValidatesFlagDomainsBeforeGate() throws Exception {
        String plainUserToken = loginToken("user");

        mockMvc.perform(post("/admin/attendance/leave-type/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"越界假期\",\"balanceRequired\":2,\"overtimeCredit\":-1,\"status\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(
                        "是否需要余额只能为 0 或 1；是否加班入账目标只能为 0 或 1；状态只能为 0 或 1"));

        mockMvc.perform(put("/admin/attendance/leave-type/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"越界假期\",\"balanceRequired\":-1,\"overtimeCredit\":2,\"status\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value(
                        "是否需要余额只能为 0 或 1；是否加班入账目标只能为 0 或 1；状态只能为 0 或 1"));
    }

    @Test
    public void attendanceGroupValidatesListConstraintsBeforeGate() throws Exception {
        String plainUserToken = loginToken("user");
        String tooManyMembers = java.util.stream.IntStream.rangeClosed(1, 501)
                .mapToObj(String::valueOf)
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));

        // 新增时 workdays 必填且非空，元素 1..7、至多 7 个。
        mockMvc.perform(post("/admin/attendance/group/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"缺工作日组\",\"shiftId\":1,\"workdays\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("每周工作日不能为空"));

        mockMvc.perform(post("/admin/attendance/group/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"超长工作日组\",\"shiftId\":1,\"workdays\":[1,2,3,4,5,6,7,1]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("每周工作日最多 7 天"));

        mockMvc.perform(post("/admin/attendance/group/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"空元素工作日组\",\"shiftId\":1,\"workdays\":[null]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("每周工作日不合法"));

        mockMvc.perform(post("/admin/attendance/group/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"越界工作日组\",\"shiftId\":1,\"workdays\":[0]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("每周工作日不合法"));

        // memberUserIds 可缺省或空列表（过 @Valid 进 gate -> 205），但元素不能为 null/非正且数量有上限。
        mockMvc.perform(post("/admin/attendance/group/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"空成员组\",\"shiftId\":1,\"workdays\":[1,2],\"memberUserIds\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(post("/admin/attendance/group/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"空元素成员组\",\"shiftId\":1,\"workdays\":[1],\"memberUserIds\":[null]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("考勤成员标识不能为空"));

        mockMvc.perform(post("/admin/attendance/group/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"非正成员组\",\"shiftId\":1,\"workdays\":[1],\"memberUserIds\":[0]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("考勤成员标识不合法"));

        mockMvc.perform(post("/admin/attendance/group/save")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"超员组\",\"shiftId\":1,\"workdays\":[1],\"memberUserIds\":"
                                + tooManyMembers + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("考勤组成员人数不能超过 500 人"));

        // 更新时缺省 workdays/memberUserIds 放行进 gate（205），显式传空列表/坏元素/超上限在校验层拒绝。
        mockMvc.perform(put("/admin/attendance/group/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"memberUserIds\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(205));

        mockMvc.perform(put("/admin/attendance/group/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"workdays\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("每周工作日不能为空"));

        mockMvc.perform(put("/admin/attendance/group/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"workdays\":[9]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("每周工作日不合法"));

        mockMvc.perform(put("/admin/attendance/group/update")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"memberUserIds\":[-1]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("考勤成员标识不合法"));
    }

    @Test
    public void attendanceLedgerGrantValidatesBatchBoundsBeforeGate() throws Exception {
        String plainUserToken = loginToken("user");
        String tooManyUsers = java.util.stream.IntStream.rangeClosed(1, 501)
                .mapToObj(String::valueOf)
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));

        mockMvc.perform(post("/admin/attendance/ledger/grant")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":1,\"userIds\":" + tooManyUsers
                                + ",\"changeHours\":8}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("一次最多发放 500 名成员"));

        mockMvc.perform(post("/admin/attendance/ledger/grant")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":1,\"userIds\":[null],\"changeHours\":8}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("发放成员标识不能为空"));

        mockMvc.perform(post("/admin/attendance/ledger/grant")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":1,\"userIds\":[0],\"changeHours\":8}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("发放成员标识不合法"));

        mockMvc.perform(post("/admin/attendance/ledger/grant")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":1,\"userIds\":[1],\"changeHours\":1000.01}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("调整小时数必须在 -1000 到 1000 之间"));

        mockMvc.perform(post("/admin/attendance/ledger/grant")
                        .header("token", plainUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaveTypeId\":1,\"userIds\":[1],\"changeHours\":-1000.01}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("调整小时数必须在 -1000 到 1000 之间"));
    }

    private String adminToken() throws Exception {
        return loginToken("admin");
    }

    private String loginToken(String username) throws Exception {
        String response = mockMvc.perform(post("/admin/system/index/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"111111\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(response, "$.data.token");
    }
}
