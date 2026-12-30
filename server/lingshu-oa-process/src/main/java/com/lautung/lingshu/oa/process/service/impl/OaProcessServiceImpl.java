package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.common.result.ResultCodeEnum;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessRecord;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.ProcessApprovalSupport;
import com.lautung.lingshu.oa.process.approval.ApprovalWriter;
import com.lautung.lingshu.oa.process.cc.CarbonCopyRecipient;
import com.lautung.lingshu.oa.process.cc.CarbonCopyService;
import com.lautung.lingshu.oa.process.condition.ConditionRecordReader;
import com.lautung.lingshu.oa.process.membership.ApprovalMembership;
import com.lautung.lingshu.oa.process.membership.ApprovalMembershipResolver;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.service.OaProcessRecordService;
import com.lautung.lingshu.oa.process.service.OaProcessService;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ConditionRecordVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import com.lautung.lingshu.oa.vo.process.TransferVo;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class OaProcessServiceImpl implements OaProcessService {

    private final OaProcessTemplateService processTemplateService;
    private final OaProcessRecordService processRecordService;
    private final OaProcessRecordRepository processRecordRepository;
    private final ApprovalMembershipResolver membershipResolver;
    private final ApprovalWriter approvalWriter;
    private final ApprovalListReader approvalListReader;
    private final CarbonCopyService carbonCopyService;
    private final OaProcessRepository processRepository;
    private final ConditionRecordReader conditionRecordReader;

    public OaProcessServiceImpl(
            OaProcessTemplateService processTemplateService,
            OaProcessRecordService processRecordService,
            OaProcessRecordRepository processRecordRepository,
            ApprovalMembershipResolver membershipResolver,
            ApprovalWriter approvalWriter,
            ApprovalListReader approvalListReader,
            CarbonCopyService carbonCopyService,
            OaProcessRepository processRepository,
            ConditionRecordReader conditionRecordReader) {
        this.processTemplateService = processTemplateService;
        this.processRecordService = processRecordService;
        this.processRecordRepository = processRecordRepository;
        this.membershipResolver = membershipResolver;
        this.approvalWriter = approvalWriter;
        this.approvalListReader = approvalListReader;
        this.carbonCopyService = carbonCopyService;
        this.processRepository = processRepository;
        this.conditionRecordReader = conditionRecordReader;
    }

    @Override
    public long countInProgress() {
        return processRepository.countByStatus(1);
    }

    @Override
    public Approval.StartOutcome startUp(SysUser user, ProcessFormVo processFormVo) {
        try {
            return approvalWriter.startUp(user, processFormVo);
        } catch (DuplicateKeyException duplicate) {
            // 这一层没有事务：重读落在新事务里，才能看见唯一索引挡住的那次提交。
            Approval.StartOutcome started =
                    approvalWriter.startedOutcome(user, processFormVo.getIdempotencyKey());
            if (started == null) {
                throw duplicate;
            }
            return started;
        }
    }

    @Override
    public Map<String, Object> show(SysUser user, Long id) {
        ReadableApproval readable = requireReadableApproval(id, user);
        Process process = readable.process();
        List<ProcessRecord> processRecordList = processRecordRepository.listByProcessId(id);
        // 审批详情只暴露审批绑定版本的发起/展示字段（review #587）：不含版本清单、未发布草稿、
        // 其他版本与设计/规则明细，审批成员（申请人/审批人/抄送人）无需模板管理权限。
        var processTemplate = processTemplateService.readForApprovalDetail(process.getProcessTemplateId());
        // isApprove 是「有可动作的任务面」（#288）：挂起中的原处理人与后加签已记账的原处理人为 false，
        // 加签任务 assignee 为 true。行标记（actionKind/挂起/催办）供详情头部呈现。
        ProcessVo viewerRow = approvalListReader.pendingRow(user, process);
        // 条件判断记录按查看者核验审批成员资格与字段可见范围后投影（#580，ADR 0094）：
        // 无权用户随整个详情被拒；旧审批无记录返回空列表，不虚构判断依据。
        List<ConditionRecordVo> conditionRecords = conditionRecordReader.readForViewer(user, process);
        return ProcessApprovalSupport.showPayload(
                process, processRecordList, processTemplate,
                readable.membership().hasActionableTask(), viewerRow, conditionRecords);
    }

    @Override
    public Process requireApprovalMember(Long processId, SysUser user) {
        return requireReadableApproval(processId, user).process();
    }

    private ReadableApproval requireReadableApproval(Long processId, SysUser user) {
        if (processId == null || user == null || user.getId() == null) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
        Process process = processRepository.getById(processId);
        if (process == null) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
        ApprovalMembership membership = membershipResolver.resolve(user, process);
        if (!membership.canRead()) {
            throw new BusinessException(ResultCodeEnum.FORBIDDEN);
        }
        return new ReadableApproval(process, membership);
    }

    private record ReadableApproval(Process process, ApprovalMembership membership) {
    }

    @Override
    public Approval.DecisionOutcome approve(SysUser user, ApprovalVo approvalVo) {
        return approvalWriter.approve(user, approvalVo);
    }

    @Override
    public Approval.WithdrawOutcome withdraw(SysUser user, Long processId) {
        return approvalWriter.withdraw(user, processId);
    }

    @Override
    public Approval.UrgeOutcome urge(SysUser user, Long processId) {
        return approvalWriter.urge(user, processId);
    }

    @Override
    public Approval.TransferOutcome transfer(SysUser user, Long processId, TransferVo transferVo) {
        return approvalWriter.transfer(user, processId, transferVo);
    }

    @Override
    public Approval.AddSignOutcome addSign(SysUser user, Long processId, AddSignVo addSignVo) {
        return approvalWriter.addSign(user, processId, addSignVo);
    }

    /**
     * 转办/加签候选目标（#288）：登录即可读、可见性由写前校验兜底（抄送 carbonCopyRecipients
     * 同约定）；投影复用 CarbonCopyRecipient，排除申请人，排除本人由客户端本地过滤；
     * 显式取满服务端上限（PageWindow.MAX_LIMIT=500，#461 review），不再落回 200 条默认窗口。
     */
    @Override
    public List<CarbonCopyRecipient> actionTargets(Long processId) {
        if (processId == null) {
            throw new BusinessException(201, "审批不存在");
        }
        Process process = processRepository.getById(processId);
        if (process == null) {
            throw new BusinessException(201, "审批不存在");
        }
        return carbonCopyService.findRecipients(process.getUserId(), 0L, PageWindow.MAX_LIMIT);
    }
}
