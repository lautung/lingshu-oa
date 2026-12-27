package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.process.repository.OaProcessTypeRepository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OaProcessTypeServiceImplTest {

    @Test
    void updateFailsExplicitlyWhenZeroRowsAffected() {
        OaProcessTypeRepository repository = mock(OaProcessTypeRepository.class);
        OaProcessTypeServiceImpl service = new OaProcessTypeServiceImpl(repository);
        when(repository.updateById(any(ProcessType.class))).thenReturn(false);

        ProcessType type = new ProcessType();
        type.setId(999L);
        type.setName("不存在");

        BusinessException error = assertThrows(BusinessException.class, () -> service.update(type));

        assertEquals(201, error.getCode());
        assertEquals("审批类型不存在", error.getMessage());
    }
}
