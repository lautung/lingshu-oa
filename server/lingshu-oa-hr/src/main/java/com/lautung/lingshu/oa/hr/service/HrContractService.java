package com.lautung.lingshu.oa.hr.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrContractEmployeeOptionVo;
import com.lautung.lingshu.oa.vo.hr.HrContractQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrContractRenewRequest;
import com.lautung.lingshu.oa.vo.hr.HrContractSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrContractVo;

import java.util.List;

/**
 * 劳动合同（#378，ADR 0071 §劳动合同）：列表/详情/按员工读（五档数据范围）、
 * 新增、续签与提前终止。续签/终止不走审批、不写 {@code hr_employee_change}。
 */
public interface HrContractService {

    IPage<HrContractVo> page(Page<HrContractVo> page, HrContractQueryVo query,
                             List<Long> deptSubtreeIds, DataScope scope);

    HrContractVo detail(Long id, DataScope scope);

    List<HrContractVo> byEmployee(Long employeeId, DataScope scope);

    List<HrContractEmployeeOptionVo> employeeOptions(DataScope scope);

    void saveContract(HrContractSaveRequest request, DataScope scope);

    /** 同事务：旧合同置「已续签」，插入新合同（生效）。 */
    void renew(Long id, HrContractRenewRequest request, DataScope scope);

    void terminate(Long id, DataScope scope);
}
