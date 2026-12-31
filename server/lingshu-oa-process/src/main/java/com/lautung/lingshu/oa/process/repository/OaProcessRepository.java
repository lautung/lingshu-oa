package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.process.mapper.OaProcessMapper;
import com.lautung.lingshu.oa.vo.process.ProcessQueryVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 审批账本持久化入口（#456，ADR 0086）：列表读、业务键回查、幂等键与在途回查、行锁读
 * 收在这里；XML 里 {@code approvalRowLiveness} 的显式存活过滤保持不动（ADR 0050）。
 */
@Repository
public class OaProcessRepository extends CrudRepository<OaProcessMapper, Process> {

    /** 审批管理列表与已发起列表共用分页读；scope 为 null 时不套数据范围。 */
    public IPage<ProcessVo> pageProcess(Page<ProcessVo> page, ProcessQueryVo query, DataScope scope) {
        return baseMapper.selectProcessPage(page, query, scope);
    }

    /** 按 id 集合批量回查审批行（行形状带发起人/模板/类型名称，已过滤已删审批行）。 */
    public List<ProcessVo> listRowsByIds(List<Long> ids) {
        return baseMapper.selectRowsByIds(ids);
    }

    /** 已处理计数：去重审批数（动作类型白名单 APPROVE/REJECT）。 */
    public long countProcessedRows(Long userId) {
        return baseMapper.countProcessedRows(userId);
    }

    /** 已处理行：按最近一次处理时间倒序，原生 LIMIT/OFFSET。 */
    public List<ProcessVo> listProcessedRows(Long userId, long offset, long limit) {
        return baseMapper.selectProcessedRows(userId, offset, limit);
    }

    /** 抄送我的计数：去重审批数。 */
    public long countCarbonCopiedRows(Long userId) {
        return baseMapper.countCarbonCopiedRows(userId);
    }

    /** 抄送我的行：原生 LIMIT/OFFSET。 */
    public List<ProcessVo> listCarbonCopiedRows(Long userId, long offset, long limit) {
        return baseMapper.selectCarbonCopiedRows(userId, offset, limit);
    }

    /** 业务键回查最近一条审批。 */
    public Optional<ProcessVo> findLatestBusinessRow(String businessType, Long businessId) {
        return Optional.ofNullable(baseMapper.selectLatestBusinessRow(businessType, businessId));
    }

    /** 业务键批量回查最近一条审批（#500）：同一 business_type 下每个 business_id 各取 id 最大者。 */
    public List<ProcessVo> listLatestBusinessRows(String businessType, List<Long> businessIds) {
        return baseMapper.selectLatestBusinessRows(businessType, businessIds);
    }

    /** 业务键回查最近 limit 条审批（最近在前，SQL 侧 LIMIT 收口）。 */
    public List<ProcessVo> listBusinessRows(String businessType, Long businessId, int limit) {
        return baseMapper.selectBusinessRows(businessType, businessId, limit);
    }

    /** 按用户 + 提交标识回查审批（幂等命中）。 */
    public Optional<Process> findByIdempotencyKey(Long userId, String idempotencyKey) {
        return Optional.ofNullable(baseMapper.selectOne(new LambdaQueryWrapper<Process>()
                .eq(Process::getUserId, userId)
                .eq(Process::getIdempotencyKey, idempotencyKey)));
    }

    /** 审批主行排他锁读（#302）：事务内首条 SQL，排除已删行。 */
    public Optional<Process> findByIdForUpdate(Long id) {
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /**
     * 在途审批按数据范围过滤并按 id 倒序分页扫描（#602 异常清单，评审 5107757262 / OCR2 S7）：
     * 数据范围与列裁剪下推到 SQL，afterId 为上一页最小 id（首页传 null）。
     */
    public List<Process> listInProgressInScope(DataScope scope, Long afterId, int limit) {
        return baseMapper.selectInProgressInScope(scope, afterId, limit);
    }

    /** 指定状态的审批数（切库恢复前检查审批中行）。 */
    public long countByStatus(Integer status) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<Process>()
                .eq(Process::getStatus, status));
        return count == null ? 0L : count;
    }

    /** 业务键 + 申请人 + 提交标识命中仍在审批中的审批行（业务单据生命周期同键重放）。 */
    public Optional<Process> findInFlightSubmission(
            String businessType, Long businessId, Long applicantId, String idempotencyKey) {
        List<Process> rows = baseMapper.selectList(new LambdaQueryWrapper<Process>()
                .eq(Process::getBusinessType, businessType)
                .eq(Process::getBusinessId, businessId)
                .eq(Process::getUserId, applicantId)
                .eq(Process::getIdempotencyKey, idempotencyKey)
                .eq(Process::getStatus, 1));
        return rows.stream().findFirst();
    }

    /** 按业务类型 + 申请人 + 提交标识回查仍在审批中的审批行（会议室预约回查业务 id）。 */
    public Optional<Process> findInFlightByApplicantAndKey(
            String businessType, Long applicantId, String idempotencyKey) {
        List<Process> rows = baseMapper.selectList(new LambdaQueryWrapper<Process>()
                .eq(Process::getBusinessType, businessType)
                .eq(Process::getUserId, applicantId)
                .eq(Process::getIdempotencyKey, idempotencyKey)
                .eq(Process::getStatus, 1));
        return rows.stream().findFirst();
    }
}
