package com.lautung.lingshu.oa.process.cc;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.membership.ProcessMembershipExtension;
import com.lautung.lingshu.oa.process.repository.OaProcessCcRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessCcRuleRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class CarbonCopyService implements CarbonCopyWriter, ProcessMembershipExtension {

    /** 选项查询默认窗口（#469）：一次最多读 200 条启用用户；HTTP 入口另受 PageWindow 上限 500 约束。 */
    public static final int DEFAULT_RECIPIENT_LIMIT = 200;

    private final OaProcessRepository processRepository;
    private final OaProcessCcRepository processCcRepository;
    private final OaProcessCcRuleRepository processCcRuleRepository;
    private final ProcessOrgReadRepository orgReadRepository;
    private final TransactionTemplate nestedTransaction;

    public CarbonCopyService(
            OaProcessRepository processRepository,
            OaProcessCcRepository processCcRepository,
            OaProcessCcRuleRepository processCcRuleRepository,
            ProcessOrgReadRepository orgReadRepository,
            PlatformTransactionManager transactionManager) {
        this.processRepository = processRepository;
        this.processCcRepository = processCcRepository;
        this.processCcRuleRepository = processCcRuleRepository;
        this.orgReadRepository = orgReadRepository;
        this.nestedTransaction = new TransactionTemplate(transactionManager);
        this.nestedTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    @Transactional
    public void copyAtStart(SysUser starter, Long processId, List<Long> recipientIds) {
        if (recipientIds == null || recipientIds.isEmpty()) {
            return;
        }
        if (starter == null || starter.getId() == null || processId == null) {
            throw denied();
        }
        Set<Long> recipients = new LinkedHashSet<>(recipientIds);
        if (recipients.contains(null)) {
            throw new BusinessException(201, "抄送人无效");
        }
        recipients.remove(starter.getId());
        if (recipients.isEmpty()) {
            return;
        }
        List<Long> activeIds = orgReadRepository.listActiveUserIds(recipients);
        if (activeIds.size() != recipients.size()) {
            throw new BusinessException(201, "抄送人不存在或已停用");
        }
        for (Long recipientId : activeIds) {
            insertGrant(processId, recipientId, "START", String.valueOf(processId), null);
        }
    }

    /** 启用的抄送人选项：默认第一页窗口，避免无界读取全部启用用户（#469）。 */
    public List<CarbonCopyRecipient> findRecipients(Long excludedUserId) {
        return findRecipients(excludedUserId, 0L, DEFAULT_RECIPIENT_LIMIT);
    }

    /** 启用的抄送人选项（排除指定 id，name/id 升序）：原生 LIMIT/OFFSET 分页窗口。 */
    public List<CarbonCopyRecipient> findRecipients(Long excludedUserId, long offset, long limit) {
        Long excluded = excludedUserId == null ? -1L : excludedUserId;
        return orgReadRepository.listEnabledRecipientsExcluding(excluded, offset, limit).stream()
                .map(user -> new CarbonCopyRecipient(user.getId(), user.getName()))
                .toList();
    }

    /**
     * 启用的目标候选（评审 5107757280）：SQL 侧先排除集合与关键字过滤再 LIMIT，
     * 关键字为姓名/用户名不区分大小写子串，空关键字保持原排序窗口行为。
     */
    public List<CarbonCopyRecipient> findRecipientsExcluding(
            Collection<Long> excludedIds, String keyword, long limit) {
        String normalized = StringUtils.hasText(keyword) ? keyword.trim() : null;
        return orgReadRepository.listEnabledRecipientsExcludingIds(excludedIds, normalized, limit).stream()
                .map(user -> new CarbonCopyRecipient(user.getId(), user.getName()))
                .toList();
    }

    @Override
    public boolean isMember(SysUser user, Process process) {
        if (user == null || user.getId() == null || process == null || process.getId() == null) {
            return false;
        }
        return processCcRepository.countActiveGrant(process.getId(), user.getId()) > 0;
    }

    @Override
    // 抄送失败只记警告（warn-and-continue）：NESTED 用保存点回滚本人授权，
    // 不把外层审批事务标记 rollback-only；不使用 REQUIRES_NEW 是因为监听在同事务内
    // 需要看到尚未提交的 oa_process 行。
    @Transactional(propagation = Propagation.NESTED)
    public void copyOnTaskCreated(CarbonCopyTrigger trigger) {
        if (trigger == null || !StringUtils.hasText(trigger.businessKey())
                || !StringUtils.hasText(trigger.taskId())) {
            return;
        }
        long processId;
        try {
            processId = Long.parseLong(trigger.businessKey());
        } catch (NumberFormatException ignored) {
            return;
        }
        Process process = processRepository.getById(processId);
        if (process == null) {
            return;
        }
        List<Long> recipientIds = processCcRuleRepository.listEnabledRecipientUserIds(
                trigger.processDefinitionKey(), trigger.taskDefinitionKey());
        for (Long recipientId : recipientIds) {
            if (recipientId.equals(process.getUserId())) {
                continue;
            }
            insertGrant(processId, recipientId, "TASK", trigger.taskId(), trigger.taskId());
        }
    }

    private void insertGrant(Long processId, Long userId, String sourceType, String sourceKey, String taskId) {
        try {
            // 每条授权各自一个保存点：PostgreSQL 唯一冲突会中止当前事务，保存点回滚后才能继续
            // 外层审批事务（#639 T03）；MySQL/H2 行为不变，重复事件仍按唯一键幂等吞掉。
            nestedTransaction.executeWithoutResult(status ->
                    processCcRepository.insertGrant(processId, userId, sourceType, sourceKey, taskId));
        } catch (DuplicateKeyException ignored) {
            // Flowable may deliver the same task event again. Unique source/task keys make retries harmless.
        }
    }

    private BusinessException denied() {
        return new BusinessException(205, "没有操作权限");
    }
}
