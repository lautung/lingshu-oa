package com.lautung.lingshu.oa.process.simulation;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.model.process.ProcessTemplateSimulationScenario;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import com.lautung.lingshu.oa.process.repository.OaBusinessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateDefRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateSimulationScenarioRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.process.SimulationApproverVo;
import com.lautung.lingshu.oa.vo.process.SimulationRunVo;
import com.lautung.lingshu.oa.vo.process.SimulationScenarioDiffVo;
import com.lautung.lingshu.oa.vo.process.SimulationScenarioRerunItemVo;
import com.lautung.lingshu.oa.vo.process.SimulationScenarioRerunVo;
import com.lautung.lingshu.oa.vo.process.SimulationScenarioVo;
import com.lautung.lingshu.oa.vo.process.SimulationStepVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 审批模拟场景与批量重跑（#605，审批二期 P6a）：授权模拟人员保存手填测试数据与模拟申请人，
 * 修改流程后按模板/版本批量重跑并比较路径变化。
 *
 * <p>每次保存与重跑都复用 {@link ProcessTemplateSimulationService}：同一真实条件判断、
 * 审批人解析与自审策略，同一数据范围校验，不读取真实业务单据、不产生真实审批、待办、通知
 * 或业务回写。保存时以当前已保存版本的成功/失败结果作为基准；批量重跑把新结果与基准比较
 * 后更新基准。场景结果只是对比材料，发布检查仍只认 {@code oa_process_template_simulation}
 * 中当前内容指纹的成功模拟。
 */
@Service
public class SimulationScenarioService {

    private static final int MAX_SCENARIOS_PER_TEMPLATE = 50;
    private static final int NAME_LIMIT = 100;
    private static final int ERROR_MESSAGE_LIMIT = 500;
    /** 测试数据/结果序列化 UTF-8 字节上限：与模拟记录同口径（1 MiB）。 */
    private static final int MAX_PERSISTED_JSON_BYTES = 1_048_576;
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ProcessTemplateSimulationService simulationService;
    private final OaProcessTemplateRepository templateRepository;
    private final OaProcessTemplateDefRepository templateDefRepository;
    private final OaBusinessTemplateRepository businessTemplateRepository;
    private final OaProcessTemplateSimulationScenarioRepository scenarioRepository;
    private final ProcessOrgReadRepository orgReadRepository;
    private final DataScopeProvider dataScopeProvider;
    private final TransactionTemplate transactionTemplate;

    public SimulationScenarioService(
            ProcessTemplateSimulationService simulationService,
            OaProcessTemplateRepository templateRepository,
            OaProcessTemplateDefRepository templateDefRepository,
            OaBusinessTemplateRepository businessTemplateRepository,
            OaProcessTemplateSimulationScenarioRepository scenarioRepository,
            ProcessOrgReadRepository orgReadRepository,
            DataScopeProvider dataScopeProvider,
            PlatformTransactionManager transactionManager) {
        this.simulationService = simulationService;
        this.templateRepository = templateRepository;
        this.templateDefRepository = templateDefRepository;
        this.businessTemplateRepository = businessTemplateRepository;
        this.scenarioRepository = scenarioRepository;
        this.orgReadRepository = orgReadRepository;
        this.dataScopeProvider = dataScopeProvider;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /** 当前操作者数据范围内某模板版本的已保存场景（按 id 升序）。 */
    public List<SimulationScenarioVo> listScenarios(Long versionId, Long operatorId) {
        ProcessTemplate version = loadVisualVersion(versionId);
        DataScope scope = dataScopeProvider.resolve(operatorId);
        List<ProcessTemplateSimulationScenario> rows =
                scenarioRepository.listForVersion(versionId, version.getTemplateId());
        Map<Long, SysUser> applicants = new LinkedHashMap<>();
        List<SimulationScenarioVo> result = new ArrayList<>();
        for (ProcessTemplateSimulationScenario row : rows) {
            SysUser applicant = applicantLookup(applicants, row.getApplicantId());
            if (!canAccessScenario(scope, applicant)) {
                continue;
            }
            result.add(toScenarioVo(row, applicant));
        }
        return result;
    }

    /**
     * 保存场景：先按当前已保存版本运行一次只读模拟作为基准（复用真实条件判断、审批人解析与
     * 数据范围校验），再持久化场景与基准结果。申请人越权/版本无效/测试数据非法等请求级错误
     * 201 拒绝并回滚本次保存（不留下半条场景或模拟记录）。
     */
    @Transactional(rollbackFor = Exception.class)
    public SimulationScenarioVo saveScenario(Long versionId, String name, Long applicantId,
                                             Map<String, Object> rawTestData, Long operatorId) {
        ProcessTemplate version = loadVisualVersion(versionId);
        Long templateId = version.getTemplateId();
        long existing = scenarioRepository.countForScope(versionId, templateId);
        if (existing >= MAX_SCENARIOS_PER_TEMPLATE) {
            throw new BusinessException(201, "模拟场景数量已达上限");
        }
        String scenarioName = resolveName(name, existing);
        Map<String, Object> testData = rawTestData == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(rawTestData);
        SimulationRunVo run = simulationService.simulateForScenario(
                versionId, applicantId, testData, operatorId);
        String testDataJson = json(testData);
        requireJsonWithinLimit(testDataJson, "测试数据");
        String resultJson = json(run);
        requireJsonWithinLimit(resultJson, "结果");

        ProcessTemplateSimulationScenario row = new ProcessTemplateSimulationScenario();
        row.setTemplateId(templateId);
        row.setProcessTemplateId(versionId);
        row.setName(scenarioName);
        row.setApplicantId(applicantId);
        row.setOperatorId(operatorId);
        row.setTestData(testDataJson);
        row.setLastSimulationId(run.getId());
        row.setLastTemplateVersionId(versionId);
        row.setLastContentFingerprint(run.getContentFingerprint());
        row.setLastSuccess(run.isSuccess() ? 1 : 0);
        row.setLastResult(resultJson);
        row.setLastErrorMessage(truncate(run.getError(), ERROR_MESSAGE_LIMIT));
        row.setLastRunTime(run.getCreateTime());
        scenarioRepository.save(row);

        SysUser applicant = orgReadRepository.findSimulationApplicantById(applicantId).orElse(null);
        return toScenarioVo(row, applicant);
    }

    /** 删除模拟场景（模拟权限 + 数据范围）；不存在或越权分别 201 明确拒绝。 */
    public void deleteScenario(Long scenarioId, Long operatorId) {
        ProcessTemplateSimulationScenario row = scenarioId == null
                ? null : scenarioRepository.getById(scenarioId);
        if (row == null) {
            throw new BusinessException(201, "模拟场景不存在");
        }
        DataScope scope = dataScopeProvider.resolve(operatorId);
        SysUser applicant = orgReadRepository.findSimulationApplicantById(row.getApplicantId())
                .orElse(null);
        if (!canAccessScenario(scope, applicant)) {
            throw new BusinessException(201, "无权操作该模拟场景");
        }
        scenarioRepository.removeById(row.getId());
    }

    /**
     * 批量重跑某模板版本的全部已保存场景并比较修改前后路径变化。
     *
     * <p>不套单个大事务：每个场景的模拟经 {@link ProcessTemplateSimulationService} 独立落库并
     * 留下当前内容指纹的运行记录；单项请求级失败（申请人越权/停用、目录字段失效）只记入该项
     * 结果，不影响其他场景。运行成功后把本次结果写回场景作为下一次比对的基准。
     */
    public SimulationScenarioRerunVo rerunScenarios(Long versionId, Long operatorId) {
        ProcessTemplate version = loadVisualVersion(versionId);
        ProcessTemplateDef def = version.getTemplateId() == null
                ? null : templateDefRepository.getById(version.getTemplateId());
        String businessType = ApprovalTemplateSupport.resolveBusinessType(
                version, def, businessTemplateRepository.listAll());
        String fingerprint = SimulationFingerprint.compute(version, def, businessType);
        DataScope scope = dataScopeProvider.resolve(operatorId);
        List<ProcessTemplateSimulationScenario> rows =
                scenarioRepository.listForVersion(versionId, version.getTemplateId());

        SimulationScenarioRerunVo batch = new SimulationScenarioRerunVo();
        batch.setTemplateVersionId(versionId);
        batch.setContentFingerprint(fingerprint);
        batch.setTotal(rows.size());
        List<SimulationScenarioRerunItemVo> items = new ArrayList<>();
        Map<Long, SysUser> applicants = new LinkedHashMap<>();
        int changedCount = 0;
        int failedCount = 0;
        for (ProcessTemplateSimulationScenario row : rows) {
            SimulationScenarioRerunItemVo item = new SimulationScenarioRerunItemVo();
            item.setScenarioId(row.getId());
            item.setName(row.getName());
            item.setApplicantId(row.getApplicantId());
            item.setPreviousContentFingerprint(row.getLastContentFingerprint());
            item.setPreviousSuccess(row.getLastSuccess() == null ? null : row.getLastSuccess() == 1);
            item.setPreviousError(row.getLastErrorMessage());
            SysUser applicant = applicantLookup(applicants, row.getApplicantId());
            if (!canAccessScenario(scope, applicant)) {
                item.setSuccess(false);
                item.setError("无权选择该申请人");
                item.setDiff(SimulationScenarioDiffer.diff(null, null));
                failedCount++;
                items.add(item);
                continue;
            }
            fillApplicant(item, applicant);
            Map<String, Object> testData;
            try {
                testData = parseTestData(row.getTestData());
            } catch (RuntimeException invalid) {
                item.setSuccess(false);
                item.setError("模拟场景测试数据格式无效");
                item.setDiff(SimulationScenarioDiffer.diff(null, null));
                failedCount++;
                items.add(item);
                continue;
            }
            SimulationRunVo run;
            try {
                run = simulationService.simulateForScenario(
                        versionId, row.getApplicantId(), testData, operatorId);
            } catch (BusinessException failure) {
                item.setSuccess(false);
                item.setError(messageOf(failure));
                item.setDiff(SimulationScenarioDiffer.diff(null, null));
                failedCount++;
                items.add(item);
                continue;
            }
            SimulationRunVo baseline = parseStoredResult(row.getLastResult());
            sanitizeResult(baseline, scope);
            SimulationScenarioDiffVo diff = SimulationScenarioDiffer.diff(baseline, run);
            item.setSuccess(run.isSuccess());
            item.setError(run.getError());
            item.setRunId(run.getId());
            item.setContentFingerprint(run.getContentFingerprint());
            item.setContentFingerprintChanged(
                    !Objects.equals(row.getLastContentFingerprint(), run.getContentFingerprint()));
            item.setChanged(diff.isChanged());
            item.setDiff(diff);
            item.setResult(run);
            if (item.getApplicantName() == null) {
                fillApplicant(item, applicant);
            }
            if (!run.isSuccess()) {
                failedCount++;
            }
            if (diff.isChanged()) {
                changedCount++;
            }
            updateScenarioAfterRun(row, versionId, run);
            items.add(item);
        }
        batch.setChanged(changedCount);
        batch.setFailed(failedCount);
        batch.setItems(items);
        return batch;
    }

    private void updateScenarioAfterRun(ProcessTemplateSimulationScenario row,
                                        Long versionId,
                                        SimulationRunVo run) {
        String resultJson = json(run);
        requireJsonWithinLimit(resultJson, "结果");
        row.setLastSimulationId(run.getId());
        row.setLastTemplateVersionId(versionId);
        row.setLastContentFingerprint(run.getContentFingerprint());
        row.setLastSuccess(run.isSuccess() ? 1 : 0);
        row.setLastResult(resultJson);
        row.setLastErrorMessage(truncate(run.getError(), ERROR_MESSAGE_LIMIT));
        row.setLastRunTime(run.getCreateTime());
        transactionTemplate.executeWithoutResult(status -> scenarioRepository.updateById(row));
    }

    /**
     * 按当前操作者数据范围裁剪历史基准结果中的审批人身份与旧范围提示，避免把此前宽范围操作者
     * 看到的信息透给当前操作者；仅用于差异比较，不回写数据库。
     */
    private void sanitizeResult(SimulationRunVo run, DataScope scope) {
        if (run == null) {
            return;
        }
        if (run.getWarnings() != null) {
            run.setWarnings(new ArrayList<>());
        }
        if (scope == null || scope.isUnrestricted() || run.getSteps() == null) {
            return;
        }
        Set<String> usernames = new LinkedHashSet<>();
        for (SimulationStepVo step : run.getSteps()) {
            if (step == null || step.getApprovers() == null) {
                continue;
            }
            for (SimulationApproverVo approver : step.getApprovers()) {
                if (approver != null && approver.isVisible()
                        && StringUtils.hasText(approver.getUsername())) {
                    usernames.add(approver.getUsername());
                }
            }
        }
        if (usernames.isEmpty()) {
            return;
        }
        Map<String, SysUser> summaries = new LinkedHashMap<>();
        for (SysUser summary : orgReadRepository.listUsersByUsernames(usernames)) {
            if (summary != null && StringUtils.hasText(summary.getUsername())) {
                summaries.put(summary.getUsername(), summary);
            }
        }
        for (SimulationStepVo step : run.getSteps()) {
            if (step == null || step.getApprovers() == null) {
                continue;
            }
            for (SimulationApproverVo approver : step.getApprovers()) {
                if (approver == null || !approver.isVisible()) {
                    continue;
                }
                SysUser summary = StringUtils.hasText(approver.getUsername())
                        ? summaries.get(approver.getUsername()) : null;
                if (summary != null && ProcessTemplateSimulationService.withinScope(summary, scope)) {
                    continue;
                }
                approver.setVisible(false);
                approver.setId(null);
                approver.setUsername(null);
                approver.setName(null);
            }
        }
    }

    private ProcessTemplate loadVisualVersion(Long versionId) {
        ProcessTemplate version = versionId == null ? null : templateRepository.getById(versionId);
        if (version == null) {
            throw new BusinessException(201, "审批模板版本不存在");
        }
        if (!ApprovalTemplateSupport.来源_可视化.equals(version.getProcessSource())) {
            throw new BusinessException(201, "流程 zip 模板不提供模拟运行");
        }
        return version;
    }

    private boolean canAccessScenario(DataScope scope, SysUser applicant) {
        if (scope == null) {
            return false;
        }
        if (scope.isUnrestricted()) {
            return true;
        }
        return applicant != null && ProcessTemplateSimulationService.withinScope(applicant, scope);
    }

    private SysUser applicantLookup(Map<Long, SysUser> cache, Long applicantId) {
        if (applicantId == null) {
            return null;
        }
        if (!cache.containsKey(applicantId)) {
            cache.put(applicantId,
                    orgReadRepository.findSimulationApplicantById(applicantId).orElse(null));
        }
        return cache.get(applicantId);
    }

    private static String resolveName(String name, long existing) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.length() > NAME_LIMIT) {
            throw new BusinessException(201, "场景名称不能超过100字");
        }
        if (trimmed.isEmpty()) {
            return "模拟场景 " + (existing + 1);
        }
        return trimmed;
    }

    private static SimulationScenarioVo toScenarioVo(ProcessTemplateSimulationScenario row,
                                                     SysUser applicant) {
        SimulationScenarioVo vo = new SimulationScenarioVo();
        vo.setId(row.getId());
        vo.setTemplateId(row.getTemplateId());
        vo.setTemplateVersionId(row.getProcessTemplateId());
        vo.setName(row.getName());
        vo.setApplicantId(row.getApplicantId());
        if (applicant != null) {
            vo.setApplicantName(StringUtils.hasText(applicant.getName())
                    ? applicant.getName() : applicant.getUsername());
            vo.setApplicantDeptId(applicant.getDeptId());
            vo.setApplicantDeptName(applicant.getDeptName());
        }
        vo.setTestData(parseTestDataQuietly(row.getTestData()));
        vo.setLastSimulationId(row.getLastSimulationId());
        vo.setLastTemplateVersionId(row.getLastTemplateVersionId());
        vo.setLastContentFingerprint(row.getLastContentFingerprint());
        vo.setLastSuccess(row.getLastSuccess() == null ? null : row.getLastSuccess() == 1);
        vo.setLastError(row.getLastErrorMessage());
        vo.setLastRunTime(row.getLastRunTime());
        vo.setCreateTime(row.getCreateTime());
        return vo;
    }

    private static void fillApplicant(SimulationScenarioRerunItemVo item, SysUser applicant) {
        if (applicant == null) {
            return;
        }
        item.setApplicantName(StringUtils.hasText(applicant.getName())
                ? applicant.getName() : applicant.getUsername());
        item.setApplicantDeptName(applicant.getDeptName());
    }

    private static Map<String, Object> parseTestData(String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> parsed = MAPPER.readValue(json, MAP_TYPE);
        return parsed == null ? new LinkedHashMap<>() : new LinkedHashMap<>(parsed);
    }

    private static Map<String, Object> parseTestDataQuietly(String json) {
        try {
            return parseTestData(json);
        } catch (RuntimeException invalid) {
            return new LinkedHashMap<>();
        }
    }

    private static SimulationRunVo parseStoredResult(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return MAPPER.readValue(json, SimulationRunVo.class);
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static String json(Object value) {
        try {
            return MAPPER.writeValueAsString(value == null ? Map.of() : value);
        } catch (RuntimeException e) {
            return "{}";
        }
    }

    private static void requireJsonWithinLimit(String text, String part) {
        if (text != null && text.getBytes(StandardCharsets.UTF_8).length > MAX_PERSISTED_JSON_BYTES) {
            throw new BusinessException(201, "模拟场景" + part + "超过大小上限");
        }
    }

    private static String truncate(String value, int limit) {
        if (value == null || value.length() <= limit) {
            return value;
        }
        return value.substring(0, limit);
    }

    private static String messageOf(BusinessException failure) {
        if (failure == null) {
            return null;
        }
        return StringUtils.hasText(failure.getMessage()) ? failure.getMessage() : failure.getMsg();
    }
}
