package com.lautung.lingshu.oa.kb.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.repository.KbDocMemberRepository;
import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceMemberRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceRepository;
import com.lautung.lingshu.oa.kb.repository.KbUserDeptRepository;
import com.lautung.lingshu.oa.kb.service.KbImageService;
import com.lautung.lingshu.oa.kb.support.KbContentSanitizer;
import com.lautung.lingshu.oa.kb.version.service.KbDocVersionService;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbDocMember;
import com.lautung.lingshu.oa.model.kb.KbNodeType;
import com.lautung.lingshu.oa.model.kb.KbRole;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import com.lautung.lingshu.oa.model.kb.KbSpaceMember;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.vo.kb.KbDocSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbMemberRequest;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * #506 文档协作者唯一索引兜底：并发撞 {@code uk_kb_doc_member} 时翻译为命名 201，不落全局 500。
 */
class KbWorkServiceImplTest {

    private final KbSpaceRepository spaceRepository = mock(KbSpaceRepository.class);
    private final KbSpaceMemberRepository spaceMemberRepository = mock(KbSpaceMemberRepository.class);
    private final KbDocRepository docRepository = mock(KbDocRepository.class);
    private final KbDocMemberRepository docMemberRepository = mock(KbDocMemberRepository.class);
    private final KbUserDeptRepository userDeptRepository = mock(KbUserDeptRepository.class);
    private final KbPermissionService permissionService = mock(KbPermissionService.class);

    private final KbWorkServiceImpl service = new KbWorkServiceImpl(
            spaceRepository,
            spaceMemberRepository,
            docRepository,
            docMemberRepository,
            userDeptRepository,
            permissionService,
            mock(KbContentSanitizer.class),
            mock(KbImageService.class),
            mock(AttachmentService.class),
            mock(KbDocVersionService.class),
            mock(PlatformTransactionManager.class));

    @Test
    void createDocRejectsInvalidStatusBeforeTakingSpaceLock() {
        KbDocSaveRequest request = new KbDocSaveRequest();
        request.setSpaceId(5L);
        request.setTitle("越界状态");
        request.setStatus(2);

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.createDoc(1L, request));

        assertEquals(201, rejection.getCode());
        assertEquals("文档状态不合法", rejection.getMessage());
        verify(spaceRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void memberValidationMessagesStayAlignedWithDto() {
        KbMemberRequest badType = memberRequest("ROLE", "READ");
        BusinessException typeRejection = assertThrows(BusinessException.class,
                () -> service.upsertSpaceMember(1L, 5L, badType));
        assertEquals(201, typeRejection.getCode());
        assertEquals("协作者目标类型不合法", typeRejection.getMessage());
        verify(spaceRepository, never()).findByIdForUpdate(any());

        KbMemberRequest badRole = memberRequest("USER", "OWNER");
        BusinessException spaceRoleRejection = assertThrows(BusinessException.class,
                () -> service.upsertSpaceMember(1L, 5L, badRole));
        assertEquals(201, spaceRoleRejection.getCode());
        assertEquals("协作者角色不合法", spaceRoleRejection.getMessage());
        verify(spaceRepository, never()).findByIdForUpdate(any());

        BusinessException docRoleRejection = assertThrows(BusinessException.class,
                () -> service.upsertDocMember(1L, 10L, badRole));
        assertEquals(201, docRoleRejection.getCode());
        assertEquals("协作者角色不合法", docRoleRejection.getMessage());

        KbMemberRequest adminRole = memberRequest("USER", "ADMIN");
        BusinessException docAdminRejection = assertThrows(BusinessException.class,
                () -> service.upsertDocMember(1L, 10L, adminRole));
        assertEquals(201, docAdminRejection.getCode());
        assertEquals("文档协作者仅支持 READ 或 EDIT", docAdminRejection.getMessage());
        verify(docRepository, never()).getById(any());
    }

    @Test
    void docMemberDuplicateKeyIsTranslatedToNamedRejection() {
        KbSpace space = new KbSpace();
        space.setId(5L);
        KbDoc doc = new KbDoc();
        doc.setId(10L);
        doc.setSpaceId(5L);
        doc.setNodeType(KbNodeType.DOC.name());
        doc.setCreatedBy(99L);
        when(docRepository.getById(10L)).thenReturn(doc);
        when(spaceRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(space));
        when(permissionService.resolveRawSpaceRole(any(), any(), any())).thenReturn(KbRole.ADMIN);
        when(userDeptRepository.existsAliveUser(7L)).thenReturn(true);
        when(userDeptRepository.listUserRefs(List.of(7L))).thenReturn(List.of());
        when(docMemberRepository.findByDocAndTarget(10L, "USER", 7L)).thenReturn(Optional.empty());
        when(docMemberRepository.save(any(KbDocMember.class)))
                .thenThrow(new DuplicateKeyException("uk_kb_doc_member"));

        KbMemberRequest request = new KbMemberRequest();
        request.setTargetType("USER");
        request.setTargetId(7L);
        request.setRole("READ");

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.upsertDocMember(1L, 10L, request));

        assertEquals(201, rejection.getCode());
        assertEquals("文档协作者已存在", rejection.getMessage());
    }

    @Test
    void spaceMemberDuplicateKeyIsTranslatedToNamedRejection() {
        KbSpace space = new KbSpace();
        space.setId(5L);
        when(spaceRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(space));
        when(permissionService.resolveRawSpaceRole(any(), any(), any())).thenReturn(KbRole.ADMIN);
        when(userDeptRepository.existsAliveUser(7L)).thenReturn(true);
        when(userDeptRepository.listUserRefs(List.of(7L))).thenReturn(List.of());
        when(spaceMemberRepository.findBySpaceAndTarget(5L, "USER", 7L)).thenReturn(Optional.empty());
        when(spaceMemberRepository.save(any(KbSpaceMember.class)))
                .thenThrow(new DuplicateKeyException("uk_kb_space_member"));

        KbMemberRequest request = new KbMemberRequest();
        request.setTargetType("USER");
        request.setTargetId(7L);
        request.setRole("READ");

        BusinessException rejection = assertThrows(BusinessException.class,
                () -> service.upsertSpaceMember(1L, 5L, request));

        assertEquals(201, rejection.getCode());
        assertEquals("空间协作者已存在", rejection.getMessage());
    }

    private static KbMemberRequest memberRequest(String targetType, String role) {
        KbMemberRequest request = new KbMemberRequest();
        request.setTargetType(targetType);
        request.setTargetId(7L);
        request.setRole(role);
        return request;
    }
}
