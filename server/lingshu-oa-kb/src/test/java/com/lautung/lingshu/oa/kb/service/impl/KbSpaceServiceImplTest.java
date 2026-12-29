package com.lautung.lingshu.oa.kb.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceMemberRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceRepository;
import com.lautung.lingshu.oa.kb.repository.KbUserDeptRepository;
import com.lautung.lingshu.oa.vo.kb.KbSpaceUpdateRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * #506 空间请求的静态值域校验先于空间行锁：畸形载荷不占锁、不进入事务写路径。
 */
class KbSpaceServiceImplTest {

    private final KbSpaceRepository spaceRepository = mock(KbSpaceRepository.class);

    private final KbSpaceServiceImpl service = new KbSpaceServiceImpl(
            spaceRepository,
            mock(KbSpaceMemberRepository.class),
            mock(KbDocRepository.class),
            mock(KbUserDeptRepository.class));

    @Test
    void updateRejectsInvalidVisibilityBeforeTakingSpaceLock() {
        KbSpaceUpdateRequest request = new KbSpaceUpdateRequest();
        request.setId(5L);
        request.setName("空间");
        request.setVisibility("PUBLIC");

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.update(request));

        assertEquals(201, rejection.getCode());
        assertEquals("空间可见范围不合法", rejection.getMessage());
        verify(spaceRepository, never()).findByIdForUpdate(any());
    }
}
