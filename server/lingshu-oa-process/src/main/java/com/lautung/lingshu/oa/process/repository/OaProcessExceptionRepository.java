package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessException;
import com.lautung.lingshu.oa.process.mapper.OaProcessExceptionMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 审批异常阻断记录持久化入口（#602，P4b）：只经 Repository 读写，Wrapper 不离开本包。
 */
@Repository
public class OaProcessExceptionRepository
        extends CrudRepository<OaProcessExceptionMapper, ProcessException> {

    /**
     * 待处理（OPEN）阻断记录按 id 倒序分页扫描（评审 OCR2 S7）：只回查列表所需列，
     * afterId 为上一页最小 id（首页传 null），避免一次全量拉取 OPEN 阻断。
     */
    public List<ProcessException> listOpenAfter(Long afterId, int limit) {
        LambdaQueryWrapper<ProcessException> query = new LambdaQueryWrapper<ProcessException>()
                .select(ProcessException::getId, ProcessException::getProcessId,
                        ProcessException::getApplicantId, ProcessException::getProcessTemplateId,
                        ProcessException::getPhase, ProcessException::getNodeId,
                        ProcessException::getNodeName, ProcessException::getReason,
                        ProcessException::getStatus, ProcessException::getCreateTime,
                        ProcessException::getUpdateTime)
                .eq(ProcessException::getStatus, "OPEN")
                .orderByDesc(ProcessException::getId);
        if (afterId != null) {
            query.lt(ProcessException::getId, afterId);
        }
        return baseMapper.selectList(query.last("LIMIT " + limit));
    }

    /** 同一审批/节点/阶段的待处理阻断记录（存在则更新原因，不重复插行）。 */
    public Optional<ProcessException> findOpenBlocked(Long processId, Long applicantId,
                                                      Long processTemplateId, String phase, String nodeId) {
        LambdaQueryWrapper<ProcessException> query = new LambdaQueryWrapper<ProcessException>()
                .eq(ProcessException::getStatus, "OPEN")
                .eq(ProcessException::getPhase, phase)
                .eq(ProcessException::getNodeId, nodeId);
        if (processId != null) {
            query.eq(ProcessException::getProcessId, processId);
        } else {
            query.isNull(ProcessException::getProcessId)
                    .eq(ProcessException::getApplicantId, applicantId)
                    .eq(ProcessException::getProcessTemplateId, processTemplateId);
        }
        return baseMapper.selectList(query.last("LIMIT 1")).stream().findFirst();
    }

    /**
     * 同一阻断键的待处理记录锁定读（评审 5107757277）：唯一约束冲突后调用，必须是当前读
     * （FOR UPDATE）才能看到对手已提交的行，避免 InnoDB RR 旧快照重读为空。
     */
    public Optional<ProcessException> findOpenBlockedForUpdate(Long processId, Long applicantId,
                                                                Long processTemplateId, String phase,
                                                                String nodeId) {
        LambdaQueryWrapper<ProcessException> query = new LambdaQueryWrapper<ProcessException>()
                .eq(ProcessException::getStatus, "OPEN")
                .eq(ProcessException::getPhase, phase)
                .eq(ProcessException::getNodeId, nodeId);
        if (processId != null) {
            query.eq(ProcessException::getProcessId, processId);
        } else {
            query.isNull(ProcessException::getProcessId)
                    .eq(ProcessException::getApplicantId, applicantId)
                    .eq(ProcessException::getProcessTemplateId, processTemplateId);
        }
        query.last("FOR UPDATE");
        return baseMapper.selectList(query).stream().findFirst();
    }

    /** 某审批的待处理阻断记录（成功流转后统一置为 RESOLVED）。 */
    public List<ProcessException> listOpenByProcessId(Long processId) {
        if (processId == null) {
            return List.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessException>()
                .eq(ProcessException::getProcessId, processId)
                .eq(ProcessException::getStatus, "OPEN"));
    }

    /** 发起阶段某申请人+模板版本的待处理阻断记录（发起成功后统一置为 RESOLVED）。 */
    public List<ProcessException> listOpenStartByApplicantAndTemplate(Long applicantId, Long processTemplateId) {
        if (applicantId == null || processTemplateId == null) {
            return List.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<ProcessException>()
                .isNull(ProcessException::getProcessId)
                .eq(ProcessException::getApplicantId, applicantId)
                .eq(ProcessException::getProcessTemplateId, processTemplateId)
                .eq(ProcessException::getPhase, "START")
                .eq(ProcessException::getStatus, "OPEN"));
    }
}
