package com.lautung.lingshu.oa.hr.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeContractMapper;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeMapper;
import com.lautung.lingshu.oa.hr.service.HrContractService;
import com.lautung.lingshu.oa.hr.service.HrEmployeeScopeGuard;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.hr.HrEmployeeContract;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrContractEmployeeOptionVo;
import com.lautung.lingshu.oa.vo.hr.HrContractQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrContractRenewRequest;
import com.lautung.lingshu.oa.vo.hr.HrContractRequest;
import com.lautung.lingshu.oa.vo.hr.HrContractSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrContractVo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * 劳动合同实现（#378，ADR 0071 §劳动合同）。
 *
 * <p>到期不落状态：只读侧按 {@code end_date} 推「已到期 / 30 天内到期」，写侧只落三态。
 * 类型值域 {@code 1/2/3/4}；无固定期限强制清空 {@code end_date}，其余类型必须填且不早于开始日期。
 * 续签 = 同事务「旧置已续签 + 新行生效」，<strong>不写异动</strong>（ADR 0071 §异动）；
 * 终止只接受生效合同。所有写动作先按 {@code scope} 读回目标合同，范围外一律按「劳动合同不存在」拒绝。
 */
@Service
public class HrContractServiceImpl implements HrContractService {

    private final HrEmployeeContractMapper contractMapper;

    private final HrEmployeeMapper employeeMapper;

    private final HrEmployeeScopeGuard scopeGuard;

    @Autowired
    public HrContractServiceImpl(HrEmployeeContractMapper contractMapper,
                                 HrEmployeeMapper employeeMapper,
                                 HrEmployeeScopeGuard scopeGuard) {
        this.contractMapper = contractMapper;
        this.employeeMapper = employeeMapper;
        this.scopeGuard = scopeGuard;
    }

    @Override
    public IPage<HrContractVo> page(Page<HrContractVo> page, HrContractQueryVo query,
                                    List<Long> deptSubtreeIds, DataScope scope) {
        HrContractQueryVo normalized = query == null ? new HrContractQueryVo() : query;
        normalized.setKeyword(normalized.getKeyword() == null ? null : normalized.getKeyword().trim());
        LocalDate today = LocalDate.now();
        return contractMapper.selectContractPage(page, normalized, deptSubtreeIds, scope, today,
                today.plusDays(HrEmployeeContract.EXPIRING_DAYS));
    }

    @Override
    public HrContractVo detail(Long id, DataScope scope) {
        HrContractVo detail = id == null ? null : contractMapper.selectContractDetail(id, scope);
        if (detail == null) {
            throw new BusinessException(201, "劳动合同不存在");
        }
        return detail;
    }

    @Override
    public List<HrContractVo> byEmployee(Long employeeId, DataScope scope) {
        if (employeeId == null) {
            return List.of();
        }
        return contractMapper.selectContractsByEmployee(employeeId, scope);
    }

    @Override
    public List<HrContractEmployeeOptionVo> employeeOptions(DataScope scope) {
        return contractMapper.selectEmployeeOptions(scope);
    }

    @Override
    @Transactional
    public void saveContract(HrContractSaveRequest request, DataScope scope) {
        HrEmployee employee = scopeGuard.require(request.getEmployeeId(), scope);
        HrEmployeeContract contract = new HrEmployeeContract();
        contract.setEmployeeId(employee.getId());
        applyFields(contract, request);
        contract.setStatus(HrEmployeeContract.STATUS_ACTIVE);
        contractMapper.insert(contract);
    }

    @Override
    @Transactional
    public void renew(Long id, HrContractRenewRequest request, DataScope scope) {
        HrEmployeeContract existing = requireActive(id, scope, "仅生效合同可续签");
        HrEmployeeContract replacement = new HrEmployeeContract();
        replacement.setEmployeeId(existing.getEmployeeId());
        applyFields(replacement, request);
        replacement.setStatus(HrEmployeeContract.STATUS_ACTIVE);

        // 状态 CAS：requireActive 读到的「生效」可能已被并发续签改掉；只有把旧行从「生效」
        // 改成「已续签」成功的那一次才允许插入新合同（ADR 0075 同一 idiom）。
        int renewed = contractMapper.update(null, new LambdaUpdateWrapper<HrEmployeeContract>()
                .eq(HrEmployeeContract::getId, existing.getId())
                .eq(HrEmployeeContract::getStatus, HrEmployeeContract.STATUS_ACTIVE)
                .set(HrEmployeeContract::getStatus, HrEmployeeContract.STATUS_RENEWED));
        if (renewed == 0) {
            throw new BusinessException(201, "合同状态已变化，请刷新后重试");
        }
        contractMapper.insert(replacement);
    }

    @Override
    @Transactional
    public void terminate(Long id, DataScope scope) {
        HrEmployeeContract existing = requireActive(id, scope, "仅生效合同可终止");
        int terminated = contractMapper.update(null, new LambdaUpdateWrapper<HrEmployeeContract>()
                .eq(HrEmployeeContract::getId, existing.getId())
                .eq(HrEmployeeContract::getStatus, HrEmployeeContract.STATUS_ACTIVE)
                .set(HrEmployeeContract::getStatus, HrEmployeeContract.STATUS_TERMINATED));
        if (terminated == 0) {
            throw new BusinessException(201, "合同状态已变化，请刷新后重试");
        }
    }

    /** 类型值域 + 开始日期必填 + 无固定期限清空结束日期 + 其他类型结束日期不早于开始日期。 */
    private void applyFields(HrEmployeeContract contract, HrContractRequest request) {
        Integer type = request.getContractType();
        if (type == null || !isValidType(type)) {
            throw new BusinessException(201, "合同类型不正确");
        }
        LocalDate startDate = request.getStartDate();
        if (startDate == null) {
            throw new BusinessException(201, "开始日期不能为空");
        }
        LocalDate endDate = request.getEndDate();
        if (type == HrEmployeeContract.TYPE_OPEN_ENDED) {
            endDate = null;
        } else if (endDate == null) {
            throw new BusinessException(201, "结束日期不能为空");
        } else if (endDate.isBefore(startDate)) {
            throw new BusinessException(201, "结束日期不能早于开始日期");
        }
        contract.setContractType(type);
        contract.setStartDate(startDate);
        contract.setEndDate(endDate);
        contract.setSignedDate(request.getSignedDate());
        contract.setRemark(request.getRemark() == null ? "" : request.getRemark().trim());
    }

    private HrEmployeeContract requireActive(Long id, DataScope scope, String rejectMessage) {
        HrEmployeeContract contract = id == null ? null : contractMapper.selectById(id);
        if (contract == null || contractMapper.selectContractDetail(id, scope) == null) {
            throw new BusinessException(201, "劳动合同不存在");
        }
        if (contract.getStatus() == null || contract.getStatus() != HrEmployeeContract.STATUS_ACTIVE) {
            throw new BusinessException(201, rejectMessage);
        }
        return contract;
    }

    private static boolean isValidType(int type) {
        return type == HrEmployeeContract.TYPE_FIXED_TERM
                || type == HrEmployeeContract.TYPE_OPEN_ENDED
                || type == HrEmployeeContract.TYPE_INTERNSHIP
                || type == HrEmployeeContract.TYPE_LABOR;
    }
}
