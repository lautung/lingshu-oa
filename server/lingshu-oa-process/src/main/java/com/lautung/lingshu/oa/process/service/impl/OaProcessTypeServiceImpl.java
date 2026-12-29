package com.lautung.lingshu.oa.process.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.process.repository.OaProcessTypeRepository;
import com.lautung.lingshu.oa.process.service.OaProcessTypeService;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * <p>
 * 审批类型 服务实现类
 * </p>
 *
 * @since 2023-02-14
 */
@Service
public class OaProcessTypeServiceImpl implements OaProcessTypeService {

    private final OaProcessTypeRepository processTypeRepository;

    public OaProcessTypeServiceImpl(OaProcessTypeRepository processTypeRepository) {
        this.processTypeRepository = processTypeRepository;
    }

    @Override
    public List<ProcessType> listAll() {
        return processTypeRepository.listAll();
    }

    @Override
    public IPage<ProcessType> findPage(Page<ProcessType> pageParam) {
        return processTypeRepository.pageAll(pageParam);
    }

    @Override
    public ProcessType findById(Long id) {
        return processTypeRepository.getById(id);
    }

    @Override
    public Map<Long, ProcessType> findByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        return processTypeRepository.listByIds(ids).stream()
                .collect(Collectors.toMap(ProcessType::getId, Function.identity(), (first, second) -> first));
    }

    @Override
    public void save(ProcessType processType) {
        processTypeRepository.save(processType);
    }

    @Override
    public void update(ProcessType processType) {
        if (processType == null || processType.getId() == null || !processTypeRepository.updateById(processType)) {
            throw new BusinessException(201, "审批类型不存在");
        }
    }

    @Override
    public void remove(Long id) {
        processTypeRepository.removeById(id);
    }
}
