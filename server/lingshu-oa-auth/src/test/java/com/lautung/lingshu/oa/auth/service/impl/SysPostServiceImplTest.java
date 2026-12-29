package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.auth.repository.SysPostRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserPostRepository;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysPost;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SysPostServiceImplTest {

    private final SysPostRepository postRepository = mock(SysPostRepository.class);
    private final SysUserPostRepository userPostRepository = mock(SysUserPostRepository.class);
    private final EmployeeArchivePort archivePort = mock(EmployeeArchivePort.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<EmployeeArchivePort> archivePortProvider = mock(ObjectProvider.class);

    private final SysPostServiceImpl service = new SysPostServiceImpl(
            postRepository, userPostRepository, archivePortProvider);

    @Test
    void removePostIsTransactionalAndLocksPostBeforeOccupancyChecksAndDelete() throws Exception {
        assertNotNull(SysPostServiceImpl.class.getMethod("removePost", Long.class)
                .getAnnotation(Transactional.class));

        SysPost post = post(5L);
        when(archivePortProvider.getIfAvailable()).thenReturn(archivePort);
        when(postRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(post));
        when(userPostRepository.countLiveUsersByPostId(5L)).thenReturn(0L);
        when(archivePort.isPostReferenced(5L)).thenReturn(false);
        when(postRepository.removeById(5L)).thenReturn(true);

        service.removePost(5L);

        InOrder order = inOrder(postRepository, userPostRepository, archivePort);
        order.verify(postRepository).findByIdForUpdate(5L);
        order.verify(userPostRepository).countLiveUsersByPostId(5L);
        order.verify(archivePort).isPostReferenced(5L);
        order.verify(postRepository).removeById(5L);
        verify(postRepository, never()).getById(any());
    }

    @Test
    void removePostRejectsMissingPostWithoutCheckingOccupancy() {
        when(postRepository.findByIdForUpdate(5L)).thenReturn(Optional.empty());

        BusinessException error = assertThrows(BusinessException.class, () -> service.removePost(5L));

        assertEquals(201, error.getCode());
        assertEquals("岗位不存在", error.getMessage());
        verifyNoInteractions(userPostRepository, archivePort);
        verify(postRepository, never()).removeById(any());
    }

    @Test
    void removePostRejectsAssignedUsersWithoutDeleting() {
        when(postRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(post(5L)));
        when(userPostRepository.countLiveUsersByPostId(5L)).thenReturn(2L);

        BusinessException error = assertThrows(BusinessException.class, () -> service.removePost(5L));

        assertEquals(201, error.getCode());
        assertEquals("岗位已分配用户，不能删除", error.getMessage());
        verifyNoInteractions(archivePort);
        verify(postRepository, never()).removeById(any());
    }

    @Test
    void removePostRejectsArchivedReferenceWithoutDeleting() {
        when(archivePortProvider.getIfAvailable()).thenReturn(archivePort);
        when(postRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(post(5L)));
        when(userPostRepository.countLiveUsersByPostId(5L)).thenReturn(0L);
        when(archivePort.isPostReferenced(5L)).thenReturn(true);

        BusinessException error = assertThrows(BusinessException.class, () -> service.removePost(5L));

        assertEquals(201, error.getCode());
        assertEquals("该岗位存在人事档案，不能删除", error.getMessage());
        verify(postRepository, never()).removeById(any());
    }

    private static SysPost post(Long id) {
        SysPost post = new SysPost();
        post.setId(id);
        post.setPostCode("dev");
        post.setName("研发岗");
        post.setStatus(1);
        return post;
    }
}
