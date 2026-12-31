package com.lautung.lingshu.oa.process.fragment;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessFragment;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import com.lautung.lingshu.oa.process.design.ProcessFragmentInstantiator;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Branch;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.ConditionNode;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.DesignNode;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Node;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.ParallelNode;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.ParallelPath;
import com.lautung.lingshu.oa.process.publication.ProcessTemplatePublishScheduleService;
import com.lautung.lingshu.oa.process.repository.OaProcessFragmentRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.vo.process.ProcessFragmentInsertRequest;
import com.lautung.lingshu.oa.vo.process.ProcessFragmentInsertVo;
import com.lautung.lingshu.oa.vo.process.ProcessFragmentSaveRequest;
import com.lautung.lingshu.oa.vo.process.ProcessFragmentSummaryVo;
import com.lautung.lingshu.oa.vo.process.ProcessFragmentVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 审批流程片段（#609，审批二期 P8a）：保存连续审批节点或条件分支的结构快照、列表、
 * 修改、删除，以及把片段作为全新标识的独立副本插入目标模板设计。
 *
 * <p>片段保存只校验结构完整性（与模板保存同口径，允许暂缺审批人/条件阈值），顶层只允许
 * 连续审批节点或条件分支（不含并行节点与子流程引用）。插入是纯变换：不写库、不修改原片段，
 * 由目标模板正常保存与发布流程负责修订递增、版本冻结、旧模拟失效与发布前重新模拟。
 * 若调用方带上目标模板版本 id，插入前先按模板保存同一口径拒绝已发布版本与预约锁定版本。
 */
@Service
public class ProcessFragmentService {

    private static final int NAME_LIMIT = 100;
    /** 片段定义与插入目标设计定义的 UTF-8 字节上限（256 KiB）：超限 201 拒绝，先于解析与写库。 */
    public static final int DEFINITION_MAX_BYTES = 256 * 1024;
    public static final String DEFINITION_TOO_LARGE_MESSAGE = "流程片段定义超过大小上限";
    public static final String DESIGN_DEFINITION_TOO_LARGE_MESSAGE = "流程设计定义超过大小上限";

    private final OaProcessFragmentRepository fragmentRepository;
    private final OaProcessTemplateRepository templateRepository;
    private final ProcessTemplatePublishScheduleService publishScheduleService;

    public ProcessFragmentService(
            OaProcessFragmentRepository fragmentRepository,
            OaProcessTemplateRepository templateRepository,
            ProcessTemplatePublishScheduleService publishScheduleService) {
        this.fragmentRepository = fragmentRepository;
        this.templateRepository = templateRepository;
        this.publishScheduleService = publishScheduleService;
    }

    /** 未删除片段分页摘要，按最新保存在前；列表不返回完整定义，读取沿用模板页授予。 */
    public IPage<ProcessFragmentSummaryVo> list(Page<ProcessFragmentSummaryVo> page) {
        Page<ProcessFragment> query = new Page<>(page.getCurrent(), page.getSize());
        IPage<ProcessFragment> found = fragmentRepository.pageAll(query);
        Page<ProcessFragmentSummaryVo> result =
                new Page<>(found.getCurrent(), found.getSize(), found.getTotal());
        List<ProcessFragmentSummaryVo> records = new ArrayList<>();
        for (ProcessFragment fragment : found.getRecords()) {
            records.add(toSummaryVo(fragment));
        }
        result.setRecords(records);
        return result;
    }

    /** 片段详情（含完整规范化定义）：列表摘要之外的按需读取。 */
    public ProcessFragmentVo detail(Long id) {
        return toVo(requireFragment(id));
    }

    /** 保存片段：校验名称、字节上限与结构后落规范化快照；不引用来源模板或子流程。 */
    @Transactional
    public ProcessFragmentVo save(ProcessFragmentSaveRequest request, Long operatorId) {
        String name = validateName(request == null ? null : request.getName());
        String definition = validateDefinition(request == null ? null : request.getDefinition());
        ProcessFragment fragment = new ProcessFragment();
        fragment.setName(name);
        fragment.setDefinition(definition);
        fragment.setCreatedBy(operatorId);
        fragmentRepository.save(fragment);
        return toVo(fragment);
    }

    /** 修改片段名称与结构快照：只改片段本身，不改任何已插入模板的独立副本。 */
    @Transactional
    public ProcessFragmentVo update(Long id, ProcessFragmentSaveRequest request) {
        ProcessFragment fragment = requireFragment(id);
        String name = validateName(request == null ? null : request.getName());
        String definition = validateDefinition(request == null ? null : request.getDefinition());
        fragment.setName(name);
        fragment.setDefinition(definition);
        fragmentRepository.updateById(fragment);
        return toVo(fragment);
    }

    /** 删除片段（软删）：已插入模板的副本不受影响。 */
    @Transactional
    public void delete(Long id) {
        requireFragment(id);
        fragmentRepository.removeById(id);
    }

    /**
     * 把片段作为独立副本插入目标模板当前设计定义：重新生成全部节点/条件/分支标识，
     * 插入到 afterNodeId 之后（同容器；为空则追加到顶层末尾），并按目标结构重新校验。
     */
    public ProcessFragmentInsertVo insert(Long fragmentId, ProcessFragmentInsertRequest request) {
        ProcessFragment fragment = requireFragment(fragmentId);
        if (request == null || !StringUtils.hasText(request.getDesignDefinition())) {
            throw new BusinessException(201, "流程设计定义不能为空");
        }
        requireWithinLimit(request.getDesignDefinition(), DESIGN_DEFINITION_TOO_LARGE_MESSAGE);
        if (request.getVersionId() != null) {
            requireWritableVersion(request.getVersionId());
        }
        ProcessFragmentInstantiator.InsertResult result;
        try {
            result = ProcessFragmentInstantiator.insert(
                    request.getDesignDefinition(), fragment.getDefinition(),
                    request.getAfterNodeId());
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(201, invalid.getMessage());
        }
        ProcessFragmentInsertVo vo = new ProcessFragmentInsertVo();
        vo.setFragmentId(fragment.getId());
        vo.setFragmentName(fragment.getName());
        vo.setDesignDefinition(result.designDefinition());
        vo.setInsertedNodeIds(result.insertedNodeIds());
        return vo;
    }

    private void requireWritableVersion(Long versionId) {
        ProcessTemplate version = templateRepository.getById(versionId);
        if (version == null) {
            throw new BusinessException(201, "审批模板不存在");
        }
        if (!ApprovalTemplateSupport.canWrite(version.getStatus())) {
            throw new BusinessException(201, "已发布的审批模板不能保存");
        }
        if (!ApprovalTemplateSupport.来源_可视化.equals(version.getProcessSource())) {
            throw new BusinessException(201, "仅可视化流程设计支持插入片段");
        }
        if (publishScheduleService.isLocked(version.getId())) {
            throw new BusinessException(201, ProcessTemplatePublishScheduleService.LOCK_EDIT_MESSAGE);
        }
    }

    private ProcessFragment requireFragment(Long id) {
        ProcessFragment fragment = id == null ? null : fragmentRepository.getById(id);
        if (fragment == null) {
            throw new BusinessException(201, "流程片段不存在");
        }
        return fragment;
    }

    private static String validateName(String rawName) {
        if (!StringUtils.hasText(rawName)) {
            throw new BusinessException(201, "流程片段名称不能为空");
        }
        String name = rawName.trim();
        if (name.codePointCount(0, name.length()) > NAME_LIMIT) {
            throw new BusinessException(201, "流程片段名称过长");
        }
        return name;
    }

    private static String validateDefinition(String rawDefinition) {
        if (!StringUtils.hasText(rawDefinition)) {
            throw new BusinessException(201, "流程片段定义不能为空");
        }
        requireWithinLimit(rawDefinition, DEFINITION_TOO_LARGE_MESSAGE);
        try {
            ProcessDesignDefinition.Definition definition =
                    ProcessFragmentInstantiator.requireFragmentDefinition(rawDefinition);
            // 规范化落库：按既有模型序列化，剔除未识别字段并统一键序/缺省值。
            return ProcessDesignDefinition.serialize(definition);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(201, invalid.getMessage());
        }
    }

    private static void requireWithinLimit(String rawDefinition, String message) {
        if (rawDefinition.getBytes(StandardCharsets.UTF_8).length > DEFINITION_MAX_BYTES) {
            throw new BusinessException(201, message);
        }
    }

    private static String fragmentSummary(String definition) {
        try {
            ProcessDesignDefinition.Definition parsed =
                    ProcessFragmentInstantiator.requireFragmentDefinition(definition);
            int[] counts = countNodes(parsed.nodes());
            List<String> parts = new ArrayList<>();
            if (counts[0] > 0) {
                parts.add(counts[0] + " 个审批节点");
            }
            if (counts[1] > 0) {
                parts.add(counts[1] + " 个条件分支");
            }
            return parts.isEmpty() ? "空片段" : String.join("、", parts);
        } catch (RuntimeException unparsable) {
            return "结构无法解析";
        }
    }

    private static int[] countNodes(List<DesignNode> nodes) {
        int approvals = 0;
        int conditions = 0;
        for (DesignNode node : nodes) {
            if (node instanceof Node) {
                approvals += 1;
            } else if (node instanceof ConditionNode condition) {
                conditions += 1;
                for (Branch branch : condition.branches()) {
                    int[] nested = countNodes(branch.nodes());
                    approvals += nested[0];
                    conditions += nested[1];
                }
                if (condition.defaultBranch() != null) {
                    int[] nested = countNodes(condition.defaultBranch().nodes());
                    approvals += nested[0];
                    conditions += nested[1];
                }
            } else if (node instanceof ParallelNode parallel) {
                for (ParallelPath path : parallel.paths()) {
                    int[] nested = countNodes(path.nodes());
                    approvals += nested[0];
                    conditions += nested[1];
                }
            }
        }
        return new int[]{approvals, conditions};
    }

    private static ProcessFragmentSummaryVo toSummaryVo(ProcessFragment fragment) {
        ProcessFragmentSummaryVo vo = new ProcessFragmentSummaryVo();
        vo.setId(fragment.getId());
        vo.setName(fragment.getName());
        vo.setSummary(fragmentSummary(fragment.getDefinition()));
        vo.setCreatedBy(fragment.getCreatedBy());
        vo.setCreateTime(fragment.getCreateTime());
        vo.setUpdateTime(fragment.getUpdateTime());
        return vo;
    }

    private static ProcessFragmentVo toVo(ProcessFragment fragment) {
        ProcessFragmentVo vo = new ProcessFragmentVo();
        vo.setId(fragment.getId());
        vo.setName(fragment.getName());
        vo.setSummary(fragmentSummary(fragment.getDefinition()));
        vo.setDefinition(fragment.getDefinition());
        vo.setCreatedBy(fragment.getCreatedBy());
        vo.setCreateTime(fragment.getCreateTime());
        vo.setUpdateTime(fragment.getUpdateTime());
        return vo;
    }
}
