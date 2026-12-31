package com.lautung.lingshu.oa.process.service;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.process.publication.BpmnUserTasks;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.util.List;
import java.io.IOException;
import org.springframework.web.multipart.MultipartFile;

/**
 * 审批模板：未发布可写，已发布能发起且只读。调用方不认状态数字。
 */
public interface ApprovalTemplate {

    IPage<ProcessTemplate> findPage(Page<ProcessTemplate> pageParam);

    ProcessTemplate read(Long id);

    /** 模板层详情：模板信息 + 版本清单（区分模板与版本）。 */
    com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo readTemplate(Long templateId);

    ProcessTemplate findUniquePublishedByProcessDefinitionKey(String processDefinitionKey);

    com.lautung.lingshu.oa.vo.process.ProcessTemplateSaveVo saveUnpublished(ProcessTemplate template);

    /**
     * 基于模板当前生效版本创建新的未发布修订（ADR 0093，#569）：复制表单、流程结构/设计定义、
     * 审批人规则与自审策略（预留点），抄送规则保持独立不复制；同一模板并发创建只允许一份未发布版本。
     */
    ProcessTemplate createRevision(Long templateId);

    /**
     * 从指定历史版本恢复内容创建新的未发布版本（ADR 0093，#570）：复制该版本的表单、流程结构/
     * 设计定义与审批人规则，记录恢复来源；不修改历史版本与当前生效版本，遵循单一未发布版本约束。
     */
    ProcessTemplate restoreVersion(Long templateId, Long versionId);

    /**
     * 发布指定未发布版本（ADR 0095，#574/#582/#583）：expectedRevision 必须等于编辑/确认时读取的
     * 修订，过期修订拒绝且不切换当前生效版本；必须填写发布说明（最多 500 字）；可视化版本还必须
     * 通过发布检查（有效成功模拟、无阻断错误）并确认全部当前风险警告；confirmedWarnings 为警告
     * code 列表，operatorId 记录为发布人。发布成功后修订递增。
     */
    void publish(Long id, Integer expectedRevision, List<String> confirmedWarnings,
                 Long operatorId, String releaseNote);

    /** 兼容旧调用：不带发布说明时记录默认说明「系统发布」。 */
    default void publish(Long id, Integer expectedRevision, List<String> confirmedWarnings,
                         Long operatorId) {
        publish(id, expectedRevision, confirmedWarnings, operatorId, DEFAULT_RELEASE_NOTE);
    }

    /** 兼容旧调用：无确认项、不记录发布人（可视化版本有风险警告时仍会拒绝）。 */
    void publish(Long id, Integer expectedRevision);

    /** 旧调用/系统自动发布使用的默认发布说明。 */
    String DEFAULT_RELEASE_NOTE = "系统发布";

    void removeUnpublished(Long id);

    List<ProcessType> findStartable();

    boolean canWrite(Long id);

    UploadedProcessDefinition uploadProcessDefinition(MultipartFile file) throws IOException;

    /** Resolves one verified publication for the actual generic approval start operation. */
    PublishedApproval resolveForInitiation(Long id);

    /** Resolves the current version of a bound business template for a business start operation. */
    PublishedApproval resolveForBusinessInitiation(String businessType, Long templateId);

    /** Restores every published template as one transaction; missing evidence fails the whole batch. */
    int restorePublished();

    record UploadedProcessDefinition(
            String processDefinitionPath, String processDefinitionKey, List<BpmnUserTasks.UserTaskRef> userTasks) { }

    record PublishedApproval(ProcessTemplate template, String processDefinitionId) { }
}
