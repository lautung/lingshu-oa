package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.process.attachment.AttachmentMapper;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Objects;

/**
 * 审批附件持久化入口（#456，ADR 0086）：草稿绑定锁读、业务附件条件查询、引用计数、
 * 过期清理与临时 key 回写收在这里，service 不再构造 Wrapper。{@link AttachmentMapper}
 * 保留原包与 bean 名（合同测试按原包引用；demo seeder 经本 Repository 读写附件）。
 */
@Repository
public class AttachmentRepository extends CrudRepository<AttachmentMapper, Attachment> {

    /** 草稿待绑定附件锁定读（FOR UPDATE）：本人 + 草稿 + PENDING + 未绑审批 + 未过期 + id 集合。 */
    public List<Attachment> listPendingForBindingForUpdate(
            Long ownerUserId, String draftId, Date createdAfter, Collection<Long> ids) {
        return baseMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getOwnerUserId, ownerUserId)
                .eq(Attachment::getDraftId, draftId)
                .eq(Attachment::getStatus, Attachment.PENDING)
                .isNull(Attachment::getProcessId)
                .ge(Attachment::getCreateTime, createdAfter)
                .in(Attachment::getId, ids)
                .last("FOR UPDATE"));
    }

    /** 按 id 锁定读（FOR UPDATE）：避开会话一级缓存并锁定附件行，供业务锁获锁后复核最新状态。 */
    public Attachment getByIdForUpdate(Long id) {
        return baseMapper.selectOne(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getId, id)
                .last("FOR UPDATE"));
    }

    /** 草稿内待绑定附件，按 id 升序。 */
    public List<Attachment> listPendingDraft(Long ownerUserId, String draftId, Date createdAfter) {
        return baseMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getOwnerUserId, ownerUserId)
                .eq(Attachment::getDraftId, draftId)
                .eq(Attachment::getStatus, Attachment.PENDING)
                .isNull(Attachment::getProcessId)
                .ge(Attachment::getCreateTime, createdAfter)
                .orderByAsc(Attachment::getId));
    }

    /** 某审批下已确认附件，按 id 升序。 */
    public List<Attachment> listAttachedByProcessId(Long processId) {
        return baseMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getProcessId, processId)
                .eq(Attachment::getStatus, Attachment.ATTACHED)
                .orderByAsc(Attachment::getId));
    }

    /** 该审批实例是否已有已挂接（ATTACHED）的未删附件（演示种子判重）。 */
    public boolean existsAttached(Long processId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getProcessId, processId)
                .eq(Attachment::getStatus, Attachment.ATTACHED));
        return count != null && count > 0;
    }

    /** 某业务行上已确认附件，按 id 升序。 */
    public List<Attachment> listAttachedByBusiness(String businessType, Long businessId) {
        return baseMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getBusinessType, businessType)
                .eq(Attachment::getBusinessId, businessId)
                .eq(Attachment::getStatus, Attachment.ATTACHED)
                .orderByAsc(Attachment::getId));
    }

    /**
     * 多个业务行上已确认的附件，按 id 升序（#504，低 228-1 批量读）：一次查询取回整组业务键，
     * 由调用方按 business_id 分组；空集合不查库（未删过滤由 {@code @TableLogic} 承担）。
     */
    public List<Attachment> listAttachedByBusinesses(
            String businessType, Collection<Long> businessIds) {
        if (businessIds == null || businessIds.isEmpty()) {
            return List.of();
        }
        List<Long> distinct = businessIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return List.of();
        }
        return baseMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getBusinessType, businessType)
                .in(Attachment::getBusinessId, distinct)
                .eq(Attachment::getStatus, Attachment.ATTACHED)
                .orderByAsc(Attachment::getId));
    }

    /** 某业务行上未软删附件（软删/数量校验候选）。 */
    public List<Attachment> listNotDeletedByBusiness(String businessType, Long businessId) {
        return baseMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getBusinessType, businessType)
                .eq(Attachment::getBusinessId, businessId)
                .ne(Attachment::getStatus, Attachment.DELETED));
    }

    /** 某业务行上指定 id 的已确认附件，按 id 升序（审批快照复制源）。 */
    public List<Attachment> listAttachedByBusinessAndIds(
            String businessType, Long businessId, Collection<Long> ids) {
        return baseMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getBusinessType, businessType)
                .eq(Attachment::getBusinessId, businessId)
                .eq(Attachment::getStatus, Attachment.ATTACHED)
                .in(Attachment::getId, ids)
                .orderByAsc(Attachment::getId));
    }

    /** 某业务行上已确认附件数（完成上传时的上限校验）。 */
    public long countAttachedByBusiness(String businessType, Long businessId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getBusinessType, businessType)
                .eq(Attachment::getBusinessId, businessId)
                .eq(Attachment::getStatus, Attachment.ATTACHED));
        return count == null ? 0L : count;
    }

    /** 某业务行上未软删附件数（创建上传时的上限校验）。 */
    public long countNotDeletedByBusiness(String businessType, Long businessId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getBusinessType, businessType)
                .eq(Attachment::getBusinessId, businessId)
                .ne(Attachment::getStatus, Attachment.DELETED));
        return count == null ? 0L : count;
    }

    /** 同一 object_key 仍被未软删附件行引用的数量（业务对象按引用计数物理删）。 */
    public long countNotDeletedByObjectKey(String objectKey) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getObjectKey, objectKey)
                .ne(Attachment::getStatus, Attachment.DELETED));
        return count == null ? 0L : count;
    }

    /**
     * 过期待清理附件：UPLOADING/PENDING/DELETED 且创建早于 cutoff，并且（未绑审批 或
     * 仍为 UPLOADING）。
     */
    public List<Attachment> listExpiredPending(Date cutoff) {
        return baseMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .in(Attachment::getStatus, List.of(
                        Attachment.UPLOADING, Attachment.PENDING, Attachment.DELETED))
                .le(Attachment::getCreateTime, cutoff)
                .and(filter -> filter.isNull(Attachment::getProcessId)
                        .or().eq(Attachment::getStatus, Attachment.UPLOADING)));
    }

    /** 已挂永久的附件中，临时对象 key 尚未清且上传凭证已过期的行。 */
    public List<Attachment> listAttachedWithExpiredTemporaryKey(Date now) {
        return baseMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getStatus, Attachment.ATTACHED)
                .isNotNull(Attachment::getTemporaryObjectKey)
                .le(Attachment::getUploadExpiresAt, now));
    }

    /** 清空临时对象 key（updateById 忽略 null 字段，必须走 wrapper 显式 set null）。 */
    public void clearTemporaryObjectKey(Long id) {
        LambdaUpdateWrapper<Attachment> update = new LambdaUpdateWrapper<>();
        update.eq(Attachment::getId, id)
                .set(Attachment::getTemporaryObjectKey, null);
        baseMapper.update(null, update);
    }
}
