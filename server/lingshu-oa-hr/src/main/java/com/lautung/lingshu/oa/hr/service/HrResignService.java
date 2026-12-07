package com.lautung.lingshu.oa.hr.service;

import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrResignQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrResignSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrResignUpdateRequest;
import com.lautung.lingshu.oa.vo.hr.HrResignVo;

import java.util.List;

/**
 * 离职单（#379，ADR 0071 §离职单）：草稿保存/编辑/删除、提交发起审批、按员工读与详情读。
 *
 * <p>生命周期在 {@code hr.application.HrDocumentLifecycle}；本接口只是传输层薄壳。
 * 全部读写按目标员工套五档数据范围。
 */
public interface HrResignService {

    List<HrResignVo> byEmployee(Long employeeId, HrResignQueryVo query, DataScope scope);

    HrResignVo detail(Long id, DataScope scope);

    HrResignVo saveDraft(HrResignSaveRequest request, DataScope scope);

    HrResignVo updateDraft(HrResignUpdateRequest request, DataScope scope);

    void removeDraft(Long id, DataScope scope);

    HrResignVo submit(Long id, String idempotencyKey, Long operatorUserId, DataScope scope);
}
