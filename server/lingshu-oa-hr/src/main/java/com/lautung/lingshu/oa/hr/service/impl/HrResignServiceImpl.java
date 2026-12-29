package com.lautung.lingshu.oa.hr.service.impl;

import com.lautung.lingshu.oa.hr.application.HrDocumentLifecycle;
import com.lautung.lingshu.oa.hr.application.HrResignDocumentAdapter;
import com.lautung.lingshu.oa.hr.repository.HrResignRepository;
import com.lautung.lingshu.oa.hr.service.HrResignService;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrResignQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrResignSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrResignUpdateRequest;
import com.lautung.lingshu.oa.vo.hr.HrResignVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 离职单实现（#379，ADR 0071）：薄壳，生命周期一律委托
 * {@link HrDocumentLifecycle} + {@link HrResignDocumentAdapter}。
 */
@Service
public class HrResignServiceImpl implements HrResignService {

    private final HrDocumentLifecycle lifecycle;

    private final HrResignDocumentAdapter adapter;

    private final HrResignRepository resignRepository;

    public HrResignServiceImpl(HrDocumentLifecycle lifecycle,
                               HrResignDocumentAdapter adapter,
                               HrResignRepository resignRepository) {
        this.lifecycle = lifecycle;
        this.adapter = adapter;
        this.resignRepository = resignRepository;
    }

    @Override
    public List<HrResignVo> byEmployee(Long employeeId, HrResignQueryVo query, DataScope scope) {
        if (employeeId == null) {
            return List.of();
        }
        lifecycle.validateStatusFilter(query == null ? null : query.getStatus());
        return resignRepository.listByEmployee(employeeId, query, scope);
    }

    @Override
    public HrResignVo detail(Long id, DataScope scope) {
        return lifecycle.detail(adapter, id, scope);
    }

    /** 草稿插入的 {@code FOR UPDATE} 员工行锁须与插入同事务，才能与删除员工串行化（#497）。 */
    @Override
    @Transactional
    public HrResignVo saveDraft(HrResignSaveRequest request, DataScope scope) {
        return lifecycle.saveDraft(adapter, request.toEntity(), scope);
    }

    @Override
    public HrResignVo updateDraft(HrResignUpdateRequest request, DataScope scope) {
        return lifecycle.updateDraft(adapter, request.getId(), request.toEntity(), scope);
    }

    @Override
    public void removeDraft(Long id, DataScope scope) {
        lifecycle.removeDraft(adapter, id, scope);
    }

    @Override
    public HrResignVo submit(Long id, String idempotencyKey, Long operatorUserId, DataScope scope) {
        return lifecycle.submit(adapter, id, idempotencyKey, operatorUserId, scope);
    }
}
