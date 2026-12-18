package com.lautung.lingshu.oa.hr.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeChangeRepository;
import com.lautung.lingshu.oa.hr.service.HrChangeService;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrChangeQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrChangeVo;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 人事异动台账实现（#379，ADR 0071 §异动）：只读分页，无写动作。
 */
@Service
public class HrChangeServiceImpl implements HrChangeService {

    private final HrEmployeeChangeRepository changeRepository;

    public HrChangeServiceImpl(HrEmployeeChangeRepository changeRepository) {
        this.changeRepository = changeRepository;
    }

    @Override
    public IPage<HrChangeVo> page(Page<HrChangeVo> page, HrChangeQueryVo query,
                                  List<Long> deptSubtreeIds, DataScope scope) {
        HrChangeQueryVo normalized = query == null ? new HrChangeQueryVo() : query;
        normalized.setKeyword(normalized.getKeyword() == null
                ? null : normalized.getKeyword().trim());
        return changeRepository.page(page, normalized, deptSubtreeIds, scope);
    }
}
