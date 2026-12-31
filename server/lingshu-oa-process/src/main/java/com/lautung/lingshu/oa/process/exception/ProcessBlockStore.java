package com.lautung.lingshu.oa.process.exception;

import com.lautung.lingshu.oa.model.process.ProcessException;
import com.lautung.lingshu.oa.process.repository.OaProcessExceptionRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 阻断记录的独立事务落库（#602）：审批人解析失败会回滚外层引擎事务（#601 阻断语义），
 * 阻断记录必须用 REQUIRES_NEW 单独提交，否则随外层回滚消失；修复后重试成功再置为 RESOLVED。
 */
@Service
public class ProcessBlockStore {

    private final OaProcessExceptionRepository exceptionRepository;

    public ProcessBlockStore(OaProcessExceptionRepository exceptionRepository) {
        this.exceptionRepository = exceptionRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void saveOrUpdateOpen(ProcessException candidate) {
        ProcessException existing = exceptionRepository.findOpenBlocked(
                candidate.getProcessId(),
                candidate.getApplicantId(),
                candidate.getProcessTemplateId(),
                candidate.getPhase(),
                candidate.getNodeId()).orElse(null);
        if (existing != null) {
            updateExisting(existing, candidate);
            return;
        }
        try {
            exceptionRepository.save(candidate);
        } catch (DataIntegrityViolationException conflict) {
            // 并发 REQUIRES_NEW 双双未查到对方未提交行后同时 INSERT：唯一约束 uk_oa_process_exception_open
            // 拦下后到者（评审 5107757277），用锁定读取出胜者行并按「重复失败更新原因」语义收口。
            ProcessException concurrent = exceptionRepository.findOpenBlockedForUpdate(
                    candidate.getProcessId(),
                    candidate.getApplicantId(),
                    candidate.getProcessTemplateId(),
                    candidate.getPhase(),
                    candidate.getNodeId()).orElse(null);
            if (concurrent == null) {
                throw conflict;
            }
            updateExisting(concurrent, candidate);
        }
    }

    private void updateExisting(ProcessException existing, ProcessException candidate) {
        existing.setNodeName(candidate.getNodeName());
        existing.setReason(candidate.getReason());
        existing.setProcessTemplateId(candidate.getProcessTemplateId());
        existing.setApplicantId(candidate.getApplicantId());
        exceptionRepository.updateById(existing);
    }
}
