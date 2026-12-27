package com.lautung.lingshu.oa.hr.service.impl;

import com.lautung.lingshu.oa.hr.application.HrDocumentLifecycle;
import com.lautung.lingshu.oa.hr.application.HrTransferDocumentAdapter;
import com.lautung.lingshu.oa.hr.repository.HrTransferRepository;
import com.lautung.lingshu.oa.hr.service.HrTransferService;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrTransferQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrTransferSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrTransferUpdateRequest;
import com.lautung.lingshu.oa.vo.hr.HrTransferVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 调岗单实现（#379，ADR 0071）：薄壳，生命周期一律委托
 * {@link HrDocumentLifecycle} + {@link HrTransferDocumentAdapter}。
 *
 * <p>列表走手写 XML（数据范围落单据上的员工部门快照与账号快照）；状态筛选先过
 * 生命周期的档位校验。
 */
@Service
public class HrTransferServiceImpl implements HrTransferService {

    private final HrDocumentLifecycle lifecycle;

    private final HrTransferDocumentAdapter adapter;

    private final HrTransferRepository transferRepository;

    public HrTransferServiceImpl(HrDocumentLifecycle lifecycle,
                                 HrTransferDocumentAdapter adapter,
                                 HrTransferRepository transferRepository) {
        this.lifecycle = lifecycle;
        this.adapter = adapter;
        this.transferRepository = transferRepository;
    }

    @Override
    public List<HrTransferVo> byEmployee(Long employeeId, HrTransferQueryVo query,
                                         DataScope scope) {
        if (employeeId == null) {
            return List.of();
        }
        lifecycle.validateStatusFilter(query == null ? null : query.getStatus());
        return transferRepository.listByEmployee(employeeId, query, scope);
    }

    @Override
    public HrTransferVo detail(Long id, DataScope scope) {
        return lifecycle.detail(adapter, id, scope);
    }

    /** 草稿插入的 {@code FOR UPDATE} 员工行锁须与插入同事务，才能与删除员工串行化（#497）。 */
    @Override
    @Transactional
    public HrTransferVo saveDraft(HrTransferSaveRequest request, DataScope scope) {
        return lifecycle.saveDraft(adapter, request.toEntity(), scope);
    }

    @Override
    public HrTransferVo updateDraft(HrTransferUpdateRequest request, DataScope scope) {
        return lifecycle.updateDraft(adapter, request.getId(), request.toEntity(), scope);
    }

    @Override
    public void removeDraft(Long id, DataScope scope) {
        lifecycle.removeDraft(adapter, id, scope);
    }

    @Override
    public HrTransferVo submit(Long id, String idempotencyKey, Long operatorUserId,
                               DataScope scope) {
        return lifecycle.submit(adapter, id, idempotencyKey, operatorUserId, scope);
    }
}
