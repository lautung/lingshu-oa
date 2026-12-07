package com.lautung.lingshu.oa.hr.service;

import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrTransferQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrTransferSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrTransferUpdateRequest;
import com.lautung.lingshu.oa.vo.hr.HrTransferVo;

import java.util.List;

/**
 * 调岗单（#379，ADR 0071 §调岗单）：草稿保存/编辑/删除、提交发起审批、按员工读与详情读。
 *
 * <p>生命周期（草稿 CAS、提交序列、同键重放、终态仲裁）在
 * {@code hr.application.HrDocumentLifecycle}；本接口只是传输层薄壳。
 * 全部读写按目标员工套五档数据范围。
 */
public interface HrTransferService {

    List<HrTransferVo> byEmployee(Long employeeId, HrTransferQueryVo query, DataScope scope);

    HrTransferVo detail(Long id, DataScope scope);

    HrTransferVo saveDraft(HrTransferSaveRequest request, DataScope scope);

    HrTransferVo updateDraft(HrTransferUpdateRequest request, DataScope scope);

    void removeDraft(Long id, DataScope scope);

    HrTransferVo submit(Long id, String idempotencyKey, Long operatorUserId, DataScope scope);
}
