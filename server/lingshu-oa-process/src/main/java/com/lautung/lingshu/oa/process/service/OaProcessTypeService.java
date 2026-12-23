package com.lautung.lingshu.oa.process.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.process.ProcessType;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 审批类型 服务类（#456，ADR 0086：显式方法取代 IService 继承）
 *
 * @since 2023-02-14
 */
public interface OaProcessTypeService {

    /** 全部审批类型。 */
    List<ProcessType> listAll();

    /** 审批类型分页。 */
    IPage<ProcessType> findPage(Page<ProcessType> pageParam);

    /** 按 id 取审批类型。 */
    ProcessType findById(Long id);

    /** 按 id 批量取审批类型（列表/可发起清单一次取回，避免逐条查询）。 */
    Map<Long, ProcessType> findByIds(Collection<Long> ids);

    /** 新增审批类型。 */
    void save(ProcessType processType);

    /** 修改审批类型。 */
    void update(ProcessType processType);

    /** 删除审批类型。 */
    void remove(Long id);
}
