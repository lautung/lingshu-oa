package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import com.lautung.lingshu.oa.process.service.OaProcessApproverRuleService;
import com.lautung.lingshu.oa.vo.process.VersionDiffItemVo;
import com.lautung.lingshu.oa.vo.process.VersionDiffVo;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 版本差异报告文案（#583）：区间/布尔/为空等条件阈值与判断条件变化不得重复拼接比较方式；
 * 首次发布展示新增摘要。
 */
class VersionDiffServiceTest {

    private final VersionDiffService service = new VersionDiffService(
            mock(OaProcessTemplateRepository.class),
            mock(OaProcessApproverRuleService.class),
            mock(ProcessOrgReadRepository.class),
            mock(ProcessDefinitionStorage.class));

    @Test
    void reportsApprovalMovedFromBranchToMainPath() {
        String approval = """
                {"id":"node_2","type":"APPROVAL","name":"财务审批","approver":{"sourceType":"DEPT_LEADER"}}
                """;
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批","approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[{"id":"branch_1","name":"大额","groups":[],"nodes":[%s]}],
                   "defaultBranch":{"id":"other","name":"默认分支","nodes":[]}}%s]}
                """;
        VersionDiffVo diff = service.diff(visual(1L, 1, design.formatted(approval, ""), "[]"),
                visual(2L, 2, design.formatted("", "," + approval), "[]"), List.of());

        assertTrue(diff.getItems().stream().anyMatch(item ->
                item.getMessage().contains("财务审批") && item.getMessage().contains("路径")));
    }

    @Test
    void betweenAndBooleanConditionChangesAreReadableWithoutDuplicatedOperators() {
        String form = """
                [{"type":"datePicker","field":"applyDate","title":"申请日期"},
                 {"type":"switch","field":"urgent","title":"加急"}]
                """;
        ProcessTemplate baseline = visual(1L, 1, """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"日期分流",
                   "branches":[
                     {"id":"branch_1","name":"大分支",
                      "groups":[{"conditions":[
                        {"field":"applyDate","operator":"BETWEEN","value":"2026-01-01","valueTo":"2026-01-31"},
                        {"field":"urgent","operator":"IS_TRUE"}
                      ]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """, form);
        ProcessTemplate candidate = visual(2L, 2, """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"日期分流",
                   "branches":[
                     {"id":"branch_1","name":"大分支",
                      "groups":[{"conditions":[
                        {"field":"applyDate","operator":"BETWEEN","value":"2026-02-01","valueTo":"2026-02-28"},
                        {"field":"urgent","operator":"IS_FALSE"}
                      ]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """, form);

        VersionDiffVo diff = service.diff(baseline, candidate, List.of());
        List<String> messages = diff.getItems().stream().map(VersionDiffItemVo::getMessage).toList();
        assertTrue(messages.contains(
                        "条件阈值变化：条件分支节点[日期分流]分支[大分支]的字段[申请日期(applyDate)]"
                                + "判断从「区间 2026-01-01 至 2026-01-31」改为「区间 2026-02-01 至 2026-02-28」"),
                messages.toString());
        assertTrue(messages.contains(
                        "判断条件变化：条件分支节点[日期分流]分支[大分支]从「加急(urgent) 是」改为「加急(urgent) 否」"),
                messages.toString());
        assertFalse(messages.stream().anyMatch(message ->
                message.contains("是 是") || message.contains("区间 区间")), messages.toString());
    }

    @Test
    void firstPublishSummarizesAddedNodesConditionsAndFormFields() {
        ProcessTemplate candidate = visual(10L, 1, """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}},
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"超过 5000 元",
                      "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """, """
                [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true}]
                """);

        VersionDiffVo diff = service.diff(null, candidate, List.of());

        assertTrue(diff.isFirstPublish());
        assertTrue(diff.isHasChanges());
        assertTrue(diff.getSummary().startsWith("首次发布："), diff.getSummary());
        assertTrue(diff.getSummary().contains("新增 2 个审批节点"), diff.getSummary());
        assertTrue(diff.getSummary().contains("新增 1 个条件分支节点"), diff.getSummary());
        assertTrue(diff.getSummary().contains("新增 1 个表单字段"), diff.getSummary());
        List<String> messages = diff.getItems().stream().map(VersionDiffItemVo::getMessage).toList();
        assertTrue(messages.contains("新增表单字段[报销金额(amount)]（必填）"), messages.toString());
        assertTrue(messages.stream().anyMatch(message ->
                message.contains("新增条件分支节点[金额分流]")
                        && message.contains("超过 5000 元")), messages.toString());
    }

    @Test
    void formFieldRequiredChangesUseSharedFormCreateSemantics() {
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """;
        ProcessTemplate optional = visual(1L, 1, design,
                "[{\"type\":\"input\",\"field\":\"reason\",\"title\":\"原因\"}]");
        ProcessTemplate customRequired = visual(2L, 2, design,
                "[{\"type\":\"input\",\"field\":\"reason\",\"title\":\"原因\","
                        + "\"$required\":\"请填写原因\"}]");

        VersionDiffVo optionalToRequired = service.diff(optional, customRequired, List.of());
        List<String> messages = optionalToRequired.getItems().stream()
                .map(VersionDiffItemVo::getMessage).toList();
        assertTrue(messages.contains("表单字段[原因(reason)]由选填改为必填"), messages.toString());

        ProcessTemplate effectRequired = visual(3L, 3, design,
                "[{\"type\":\"input\",\"field\":\"reason\",\"title\":\"原因\","
                        + "\"effect\":{\"required\":true}}]");
        VersionDiffVo effectDiff = service.diff(optional, effectRequired, List.of());
        assertTrue(effectDiff.getItems().stream().map(VersionDiffItemVo::getMessage)
                        .toList().contains("表单字段[原因(reason)]由选填改为必填"),
                effectDiff.getItems().toString());

        VersionDiffVo requiredToOptional = service.diff(customRequired, optional, List.of());
        assertTrue(requiredToOptional.getItems().stream().map(VersionDiffItemVo::getMessage)
                        .toList().contains("表单字段[原因(reason)]由必填改为选填"),
                requiredToOptional.getItems().toString());

        // 布尔必填改为自定义消息仍都是必填：不应报告必填性变化。
        ProcessTemplate boolRequired = visual(4L, 4, design,
                "[{\"type\":\"input\",\"field\":\"reason\",\"title\":\"原因\",\"$required\":true}]");
        VersionDiffVo messageOnly = service.diff(boolRequired, customRequired, List.of());
        assertTrue(messageOnly.getItems().isEmpty(), messageOnly.getItems().toString());
    }

    @Test
    void resolvesOnlyReferencedOrganisationNamesInBatchAndSkipsFullLists() {
        ProcessOrgReadRepository org = mock(ProcessOrgReadRepository.class);
        VersionDiffService diffService = new VersionDiffService(
                mock(OaProcessTemplateRepository.class),
                mock(OaProcessApproverRuleService.class),
                org,
                mock(ProcessDefinitionStorage.class));
        SysUser zhang = new SysUser();
        zhang.setId(3L);
        zhang.setName("张三");
        SysUser eve = new SysUser();
        eve.setId(5L);
        eve.setName("小叶");
        SysRole role = new SysRole();
        role.setId(826L);
        role.setRoleName("财务角色");
        SysPost post = new SysPost();
        post.setId(812L);
        post.setName("复核岗位");
        when(org.listEnabledUsersByIds(anyCollection())).thenReturn(List.of(zhang, eve));
        when(org.listAliveRolesByIds(anyCollection())).thenReturn(List.of(role));
        when(org.listEnabledPostsByIds(anyCollection())).thenReturn(List.of(post));

        String baseline = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"人员审批",
                   "approver":{"sourceType":"USER","targetId":3}},
                  {"id":"node_2","type":"APPROVAL","name":"角色审批",
                   "approver":{"sourceType":"ROLE","targetId":826}},
                  {"id":"node_3","type":"APPROVAL","name":"岗位审批",
                   "approver":{"sourceType":"POST","targetId":812}},
                  {"id":"node_4","type":"APPROVAL","name":"转交审批",
                   "approver":{"sourceType":"DEPT_LEADER"},
                   "selfApproval":{"mode":"TRANSFER","transferUser":4}}
                ]}
                """;
        String candidate = baseline
                .replace("\"targetId\":3", "\"targetId\":5")
                .replace("\"targetId\":826", "\"targetId\":827")
                .replace("\"targetId\":812", "\"targetId\":813")
                .replace("\"transferUser\":4", "\"transferUser\":999");

        VersionDiffVo diff = diffService.diff(
                visual(1L, 1, baseline, "[]"), visual(2L, 2, candidate, "[]"), List.of());

        List<String> messages = diff.getItems().stream().map(VersionDiffItemVo::getMessage).toList();
        assertTrue(messages.stream().anyMatch(message ->
                message.contains("张三") && message.contains("小叶")), messages.toString());
        assertTrue(messages.stream().anyMatch(message ->
                message.contains("财务角色") && message.contains("#827")), messages.toString());
        assertTrue(messages.stream().anyMatch(message ->
                message.contains("复核岗位") && message.contains("#813")), messages.toString());
        assertTrue(messages.stream().anyMatch(message ->
                message.contains("#4") && message.contains("#999")), messages.toString());
        verify(org, never()).listEnabledUsers();
        verify(org, never()).listAliveRoles();
        verify(org, never()).listEnabledPosts();
        verify(org, times(1)).listEnabledUsersByIds(Set.of(3L, 5L, 4L, 999L));
        verify(org, times(1)).listAliveRolesByIds(Set.of(826L, 827L));
        verify(org, times(1)).listEnabledPostsByIds(Set.of(812L, 813L));
    }

    @Test
    void doesNotQueryOrganisationNamesWhenNoApproverReferencesChanged() {
        ProcessOrgReadRepository org = mock(ProcessOrgReadRepository.class);
        VersionDiffService diffService = new VersionDiffService(
                mock(OaProcessTemplateRepository.class),
                mock(OaProcessApproverRuleService.class),
                org,
                mock(ProcessDefinitionStorage.class));
        String design = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"部门审批",
                   "approver":{"sourceType":"DEPT_LEADER"}}
                ]}
                """;

        VersionDiffVo diff = diffService.diff(
                visual(1L, 1, design, "[]"), visual(2L, 2, design, "[]"), List.of());

        assertTrue(diff.getItems().isEmpty(), diff.getItems().toString());
        verifyNoInteractions(org);
    }

    @Test
    void reportsApprovalModeTimeLimitAndBackupApproverChangesWithBeforeAndAfterValues() {
        ProcessOrgReadRepository org = mock(ProcessOrgReadRepository.class);
        SysRole role = new SysRole();
        role.setId(826L);
        role.setRoleName("财务角色");
        SysUser zhang = new SysUser();
        zhang.setId(3L);
        zhang.setName("张三");
        SysUser li = new SysUser();
        li.setId(4L);
        li.setName("李四");
        when(org.listEnabledUsersByIds(anyCollection())).thenReturn(List.of(zhang, li));
        when(org.listAliveRolesByIds(anyCollection())).thenReturn(List.of(role));
        VersionDiffService diffService = new VersionDiffService(
                mock(OaProcessTemplateRepository.class),
                mock(OaProcessApproverRuleService.class),
                org,
                mock(ProcessDefinitionStorage.class));
        ProcessTemplate baseline = visual(1L, 1, """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3},
                   "approvalMode":"OR"}
                ]}
                """, "[]");
        ProcessTemplate candidate = visual(2L, 2, """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"财务审批",
                   "approver":{"sourceType":"USER","targetId":3},
                   "approvalMode":"COUNTERSIGN","timeLimitHours":24,
                   "backupApprover":{"sourceType":"ROLE","targetId":826}}
                ]}
                """, "[]");

        VersionDiffVo diff = diffService.diff(baseline, candidate, List.of());

        List<VersionDiffItemVo> items = diff.getItems();
        VersionDiffItemVo mode = itemOf(items, "APPROVAL_MODE");
        assertEquals("CHANGED", mode.getChangeType());
        assertEquals("审批方式变化：审批节点[财务审批]从「或签」改为「会签」", mode.getMessage());
        assertEquals("或签", mode.getBefore());
        assertEquals("会签", mode.getAfter());
        VersionDiffItemVo timeLimit = itemOf(items, "TIME_LIMIT");
        assertEquals("CHANGED", timeLimit.getChangeType());
        assertEquals("办理时限变化：审批节点[财务审批]从「不限时」改为「24 小时」", timeLimit.getMessage());
        assertEquals("不限时", timeLimit.getBefore());
        assertEquals("24 小时", timeLimit.getAfter());
        VersionDiffItemVo backup = itemOf(items, "BACKUP_APPROVER");
        assertEquals("CHANGED", backup.getChangeType());
        assertEquals("备用审批人变化：审批节点[财务审批]从「未配置」改为「角色（财务角色）」",
                backup.getMessage());
        assertEquals("未配置", backup.getBefore());
        assertEquals("角色（财务角色）", backup.getAfter());

        // 反向比较（会签/24 小时/备用人 → 或签/不限时/未配置）展示相反的前后值。
        VersionDiffVo reverse = diffService.diff(candidate, baseline, List.of());
        VersionDiffItemVo reverseBackup = itemOf(reverse.getItems(), "BACKUP_APPROVER");
        assertEquals("角色（财务角色）", reverseBackup.getBefore());
        assertEquals("未配置", reverseBackup.getAfter());
        VersionDiffItemVo reverseTimeLimit = itemOf(reverse.getItems(), "TIME_LIMIT");
        assertEquals("24 小时", reverseTimeLimit.getBefore());
        assertEquals("不限时", reverseTimeLimit.getAfter());
    }

    @Test
    void reportsParallelNodePathsAddRemoveRenameAndOrderChanges() {
        String baseline = """
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行","paths":[
                    {"id":"path_1","name":"财务路径","nodes":[
                      {"id":"node_1","type":"APPROVAL","name":"财务审批",
                       "approver":{"sourceType":"DEPT_LEADER"}}
                    ]},
                    {"id":"path_2","name":"行政路径","nodes":[
                      {"id":"node_2","type":"APPROVAL","name":"行政审批",
                       "approver":{"sourceType":"DEPT_LEADER"}}
                    ]}
                  ]}
                ]}
                """;
        String candidate = """
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"财务行政并行","paths":[
                    {"id":"path_2","name":"行政复核","nodes":[
                      {"id":"node_2","type":"APPROVAL","name":"行政审批",
                       "approver":{"sourceType":"DEPT_LEADER"}}
                    ]},
                    {"id":"path_1","name":"财务路径","nodes":[
                      {"id":"node_1","type":"APPROVAL","name":"财务审批",
                       "approver":{"sourceType":"DEPT_LEADER"}}
                    ]},
                    {"id":"path_3","name":"法务路径","nodes":[
                      {"id":"node_3","type":"APPROVAL","name":"法务审批",
                       "approver":{"sourceType":"DEPT_LEADER"}}
                    ]}
                  ]}
                ]}
                """;
        VersionDiffVo diff = service.diff(visual(1L, 1, baseline, "[]"),
                visual(2L, 2, candidate, "[]"), List.of());

        List<String> messages = diff.getItems().stream().map(VersionDiffItemVo::getMessage).toList();
        assertTrue(messages.contains("并行节点改名：[部门并行] 改为 [财务行政并行]"), messages.toString());
        assertTrue(messages.contains("并行路径改名：并行节点[财务行政并行]的[行政路径]改为[行政复核]"),
                messages.toString());
        assertTrue(messages.contains("新增并行路径：并行节点[财务行政并行]的路径[法务路径]"
                + "（路径内节点：法务审批）"), messages.toString());
        assertTrue(messages.contains("并行路径顺序变化：并行节点[财务行政并行]"
                + "的路径顺序从「财务路径 → 行政路径」调整为「行政复核 → 财务路径」"),
                messages.toString());
        VersionDiffItemVo order = diff.getItems().stream()
                .filter(item -> "PARALLEL".equals(item.getCategory())
                        && "REORDERED".equals(item.getChangeType()))
                .findFirst().orElseThrow();
        assertEquals("财务路径 → 行政路径", order.getBefore());
        assertEquals("行政复核 → 财务路径", order.getAfter());

        // 删除并行节点与路径。
        VersionDiffVo removed = service.diff(visual(2L, 2, candidate, "[]"),
                visual(1L, 1, baseline, "[]"), List.of());
        List<String> removedMessages = removed.getItems().stream()
                .map(VersionDiffItemVo::getMessage).toList();
        assertTrue(removedMessages.contains("并行路径改名：并行节点[部门并行]的[行政复核]改为[行政路径]"),
                removedMessages.toString());
        assertTrue(removedMessages.contains("删除并行路径：并行节点[部门并行]的路径[法务路径]"),
                removedMessages.toString());

        VersionDiffVo addedParallel = service.diff(visual(1L, 1, """
                {"version":1,"nodes":[]}
                """, "[]"), visual(2L, 2, baseline, "[]"), List.of());
        List<String> addedMessages = addedParallel.getItems().stream()
                .map(VersionDiffItemVo::getMessage).toList();
        assertTrue(addedMessages.contains("新增并行节点[部门并行]（并行路径：财务路径 → 行政路径）"),
                addedMessages.toString());
        assertEquals("PARALLEL", addedParallel.getItems().stream()
                .filter(item -> item.getMessage().startsWith("新增并行节点"))
                .findFirst().orElseThrow().getCategory());
    }

    @Test
    void reportsNodeMovedBetweenParallelPathsWithKindLabel() {
        String design = """
                {"version":1,"nodes":[
                  {"id":"par_1","type":"PARALLEL","name":"部门并行","paths":[
                    {"id":"path_1","name":"财务路径","nodes":[%s]},
                    {"id":"path_2","name":"行政路径","nodes":[%s]}
                  ]}
                ]}
                """;
        String moved = """
                {"id":"node_1","type":"APPROVAL","name":"财务审批","approver":{"sourceType":"DEPT_LEADER"}}
                """;
        VersionDiffVo diff = service.diff(visual(1L, 1, design.formatted(moved, ""), "[]"),
                visual(2L, 2, design.formatted("", moved), "[]"), List.of());

        List<String> messages = diff.getItems().stream().map(VersionDiffItemVo::getMessage).toList();
        assertTrue(messages.stream().anyMatch(message ->
                message.startsWith("审批节点[财务审批]路径变化：")
                        && message.contains("财务路径") && message.contains("行政路径")),
                messages.toString());
    }

    @Test
    void usesConditionCatalogLabelsForBusinessFields() {
        String design = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"金额分流",
                   "branches":[
                     {"id":"branch_1","name":"大额",
                      "groups":[{"conditions":[{"field":"totalAmount","operator":"GT","value":"5000"}]}],
                      "nodes":[{"id":"node_1","type":"APPROVAL","name":"财务审批",
                                "approver":{"sourceType":"DEPT_LEADER"}}]}
                   ],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        String candidate = design.replace("\"value\":\"5000\"", "\"value\":\"10000\"");
        List<ConditionFieldDefinition> catalog = List.of(
                ConditionFieldDefinition.of("totalAmount", "报销合计", ConditionFieldType.NUMBER));

        VersionDiffVo diff = service.diff(visual(1L, 1, design, "[]"),
                visual(2L, 2, candidate, "[]"), catalog);

        List<String> messages = diff.getItems().stream().map(VersionDiffItemVo::getMessage).toList();
        assertTrue(messages.contains("条件阈值变化：条件分支节点[金额分流]分支[大额]"
                + "的字段[报销合计(totalAmount)]判断从「大于 5000」改为「大于 10000」"),
                messages.toString());
        VersionDiffItemVo item = itemOf(diff.getItems(), "CONDITION");
        assertEquals("报销合计(totalAmount) 大于 5000", item.getBefore());
        assertEquals("报销合计(totalAmount) 大于 10000", item.getAfter());
    }

    private static VersionDiffItemVo itemOf(List<VersionDiffItemVo> items, String category) {
        return items.stream().filter(item -> category.equals(item.getCategory()))
                .findFirst().orElseThrow(() -> new AssertionError("缺少分类 " + category + "：" + items));
    }

    private static ProcessTemplate visual(long id, int versionNo, String design, String formProps) {
        ProcessTemplate template = new ProcessTemplate();
        template.setId(id);
        template.setVersionNo(versionNo);
        template.setProcessSource(ApprovalTemplateSupport.来源_可视化);
        template.setDesignDefinition(design);
        template.setFormProps(formProps);
        return template;
    }
}
