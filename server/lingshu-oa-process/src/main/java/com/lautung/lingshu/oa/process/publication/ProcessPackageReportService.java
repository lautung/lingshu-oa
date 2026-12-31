package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.model.system.SysRole;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.ProcessDefinitionStorage;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import com.lautung.lingshu.oa.process.service.OaProcessApproverRuleService;
import com.lautung.lingshu.oa.vo.process.PackageApprovalNodeVo;
import com.lautung.lingshu.oa.vo.process.PackageApproverRuleVo;
import com.lautung.lingshu.oa.vo.process.ProcessPackageReportVo;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 流程包结构报告读取（#610，P8b）：上传响应与模板版本详情共用同一份结构分析；
 * 权限与模板读取一致（页面授予），只读不写，不改变上传、审批人检查、发布校验及执行入口。
 */
@Service
public class ProcessPackageReportService {

    private final OaProcessTemplateRepository templateRepository;
    private final ProcessDefinitionStorage processDefinitionStorage;
    private final OaProcessApproverRuleService approverRuleService;
    private final ProcessOrgReadRepository orgReadRepository;

    public ProcessPackageReportService(
            OaProcessTemplateRepository templateRepository,
            ProcessDefinitionStorage processDefinitionStorage,
            OaProcessApproverRuleService approverRuleService,
            ProcessOrgReadRepository orgReadRepository) {
        this.templateRepository = templateRepository;
        this.processDefinitionStorage = processDefinitionStorage;
        this.approverRuleService = approverRuleService;
        this.orgReadRepository = orgReadRepository;
    }

    /** 上传流程 zip 后立即生成结构报告（尚未保存模板，无审批人规则）。 */
    public ProcessPackageReportVo reportForUploaded(String processDefinitionPath,
                                                    String processDefinitionKey) {
        byte[] zip = readContentAddressed(processDefinitionPath);
        return enrich(BpmnPackageReportAnalyzer.analyze(zip, processDefinitionKey, List.of()),
                List.of());
    }

    /** 模板版本详情查看结构报告：只支持上传流程包版本，回显该版本已保存的审批人规则。 */
    public ProcessPackageReportVo reportForVersion(Long versionId) {
        ProcessTemplate version = versionId == null ? null : templateRepository.getById(versionId);
        if (version == null) {
            throw new BusinessException(201, "审批模板版本不存在");
        }
        if (!ApprovalTemplateSupport.来源_上传.equals(version.getProcessSource())) {
            throw new BusinessException(201, "仅上传流程包版本支持查看流程包结构分析");
        }
        String path = version.getProcessDefinitionPath();
        if (!StringUtils.hasText(path)) {
            throw new BusinessException(201, "流程 zip 不存在或无法读取");
        }
        byte[] zip = readContentAddressed(path);
        List<ProcessApproverRule> rules = approverRuleService.findRules(version.getId());
        return enrich(BpmnPackageReportAnalyzer.analyze(
                zip, version.getProcessDefinitionKey(), rules), rules);
    }

    private byte[] readContentAddressed(String path) {
        if (!StringUtils.hasText(path)) {
            throw new BusinessException(201, "流程 zip 不存在或无法读取");
        }
        String sha256;
        try {
            sha256 = processDefinitionStorage.sha256(path);
        } catch (IOException missing) {
            throw new BusinessException(201, "流程 zip 不存在或无法读取");
        } catch (IllegalArgumentException invalidPath) {
            throw new BusinessException(201, "流程 zip 路径无效");
        }
        if (!processDefinitionStorage.isContentAddressedPath(path, sha256)) {
            throw new BusinessException(201, "流程 zip 路径必须由内容摘要确定");
        }
        try (InputStream content = processDefinitionStorage.open(path)) {
            if (content == null) {
                throw new BusinessException(201, "流程 zip 不存在或无法读取");
            }
            return content.readAllBytes();
        } catch (IOException missing) {
            throw new BusinessException(201, "流程 zip 不存在或无法读取");
        } catch (IllegalArgumentException invalidPath) {
            throw new BusinessException(201, "流程 zip 路径无效");
        }
    }

    /** 规则目标名称回显（按当前组织解析；停用/删除目标保持空，由前端显示占位）。 */
    private ProcessPackageReportVo enrich(ProcessPackageReportVo report,
                                          List<ProcessApproverRule> rules) {
        if (report == null || rules == null || rules.isEmpty()) {
            return report;
        }
        Set<Long> userIds = new LinkedHashSet<>();
        Set<Long> roleIds = new LinkedHashSet<>();
        Set<Long> postIds = new LinkedHashSet<>();
        for (ProcessApproverRule rule : rules) {
            if (rule == null || rule.getTargetId() == null) {
                continue;
            }
            if ("USER".equals(rule.getSourceType())) {
                userIds.add(rule.getTargetId());
            } else if ("ROLE".equals(rule.getSourceType())) {
                roleIds.add(rule.getTargetId());
            } else if ("POST".equals(rule.getSourceType())) {
                postIds.add(rule.getTargetId());
            }
        }
        Map<Long, String> userNames = new LinkedHashMap<>();
        if (!userIds.isEmpty()) {
            for (SysUser user : orgReadRepository.listEnabledUsersByIds(userIds)) {
                userNames.put(user.getId(), user.getName());
            }
        }
        Map<Long, String> roleNames = new LinkedHashMap<>();
        if (!roleIds.isEmpty()) {
            for (SysRole role : orgReadRepository.listAliveRolesByIds(roleIds)) {
                roleNames.put(role.getId(), role.getRoleName());
            }
        }
        Map<Long, String> postNames = new LinkedHashMap<>();
        if (!postIds.isEmpty()) {
            for (SysPost post : orgReadRepository.listEnabledPostsByIds(postIds)) {
                postNames.put(post.getId(), post.getName());
            }
        }
        for (PackageApprovalNodeVo node : report.getApprovalNodes()) {
            PackageApproverRuleVo rule = node.getApproverRule();
            if (rule == null || rule.getTargetId() == null || !StringUtils.hasText(rule.getSourceType())) {
                continue;
            }
            Long targetId = rule.getTargetId();
            switch (rule.getSourceType()) {
                case "USER" -> rule.setTargetName(userNames.get(targetId));
                case "ROLE" -> rule.setTargetName(roleNames.get(targetId));
                case "POST" -> rule.setTargetName(postNames.get(targetId));
                default -> {
                    // 部门负责人来源按发起人部门解析，无固定目标。
                }
            }
        }
        return report;
    }
}
