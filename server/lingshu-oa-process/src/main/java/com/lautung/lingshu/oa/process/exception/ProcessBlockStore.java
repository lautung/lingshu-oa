package com.lautung.lingshu.oa.process.exception;

import com.lautung.lingshu.oa.model.process.ProcessException;
import com.lautung.lingshu.oa.process.repository.OaProcessExceptionRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 阻断记录的独立事务落库（#602）：审批人解析失败会回滚外层引擎事务（#601 阻断语义），
 * 阻断记录必须用 REQUIRES_NEW 单独提交，否则随外层回滚消失；修复后重试成功再置为 RESOLVED。
 */
@Service
public class ProcessBlockStore {

    private final OaProcessExceptionRepository exceptionRepository;
    private final TransactionTemplate requiresNew;

    public ProcessBlockStore(OaProcessExceptionRepository exceptionRepository,
                             PlatformTransactionManager transactionManager) {
        this.exceptionRepository = exceptionRepository;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * 并发唯一冲突恢复必须在冲突事务完全回滚后进入新的独立事务（#639 T03）：PostgreSQL 在
     * 唯一约束冲突后会中止整个事务，事务内捕获 {@link DuplicateKeyException} 再查询会得到
     * "current transaction is aborted"；MySQL/H2 在事务内直接继续查询则依赖各自错误语义。
     * 这里捕获移出 REQUIRES_NEW 事务模板之外，三种库都在干净的新事务里读取胜者行并更新。
     */
    public void saveOrUpdateOpen(ProcessException candidate) {
        try {
            requiresNew.executeWithoutResult(status -> upsert(candidate));
        } catch (DuplicateKeyException conflict) {
            requiresNew.executeWithoutResult(status -> updateConcurrentWinner(candidate, conflict));
        }
    }

    private void upsert(ProcessException candidate) {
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
        exceptionRepository.save(candidate);
    }

    private void updateConcurrentWinner(ProcessException candidate, DuplicateKeyException conflict) {
        // 并发 REQUIRES_NEW 双双未查到对方未提交行后同时 INSERT：唯一约束 uk_oa_process_exception_open
        // 拦下后到者（评审 5107757277），在干净的新事务里用锁定读取出胜者行并按「重复失败更新原因」收口。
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

    private void updateExisting(ProcessException existing, ProcessException candidate) {
        existing.setNodeName(candidate.getNodeName());
        existing.setReason(candidate.getReason());
        existing.setProcessTemplateId(candidate.getProcessTemplateId());
        existing.setApplicantId(candidate.getApplicantId());
        exceptionRepository.updateById(existing);
    }
}
