package com.lautung.lingshu.oa.process.cc;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.repository.OaProcessCcRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessCcRuleRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CarbonCopyServiceTest {

    private final OaProcessRepository processRepository = mock(OaProcessRepository.class);
    private final OaProcessCcRepository processCcRepository = mock(OaProcessCcRepository.class);
    private final OaProcessCcRuleRepository processCcRuleRepository =
            mock(OaProcessCcRuleRepository.class);
    private final ProcessOrgReadRepository orgReadRepository = mock(ProcessOrgReadRepository.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final CarbonCopyService service = new CarbonCopyService(
            processRepository, processCcRepository, processCcRuleRepository, orgReadRepository,
            transactionManager);

    @BeforeEach
    void stubTransactions() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(mock(TransactionStatus.class));
    }

    @Test
    void copyAtStartIgnoresEmptyRecipientLists() {
        service.copyAtStart(user(1L), 9L, null);
        service.copyAtStart(user(1L), 9L, List.of());

        verifyNoInteractions(processCcRepository);
    }

    @Test
    void copyAtStartRequiresIdentityAndProcess() {
        assertEquals(205, code(() -> service.copyAtStart(null, 9L, List.of(2L))));
        assertEquals(205, code(() -> service.copyAtStart(user(null), 9L, List.of(2L))));
        assertEquals(205, code(() -> service.copyAtStart(user(1L), null, List.of(2L))));
    }

    @Test
    void copyAtStartRejectsNullAndInactiveRecipients() {
        assertEquals(201, code(() -> service.copyAtStart(user(1L), 9L, java.util.Arrays.asList(2L, null))));

        when(orgReadRepository.listActiveUserIds(any())).thenReturn(List.of(2L));
        assertEquals(201, code(() -> service.copyAtStart(user(1L), 9L, List.of(2L, 3L))));
    }

    @Test
    void copyAtStartSkipsTheStarterAndInsertsEachRecipient() {
        when(orgReadRepository.listActiveUserIds(
                org.mockito.ArgumentMatchers.argThat(ids -> ids != null
                        && ids.size() == 1 && ids.contains(2L))))
                .thenReturn(List.of(2L));

        service.copyAtStart(user(1L), 9L, List.of(1L, 2L));

        verify(processCcRepository, times(1))
                .insertGrant(9L, 2L, "START", "9", null);
    }

    @Test
    void copyAtStartReturnsWhenOnlyTheStarterWasNamed() {
        service.copyAtStart(user(1L), 9L, List.of(1L));

        verify(orgReadRepository, never()).listActiveUserIds(any());
    }

    @Test
    void duplicateGrantsAreSwallowed() {
        when(orgReadRepository.listActiveUserIds(any())).thenReturn(List.of(2L));
        doThrow(new DuplicateKeyException("duplicate"))
                .when(processCcRepository).insertGrant(9L, 2L, "START", "9", null);

        service.copyAtStart(user(1L), 9L, List.of(2L));
    }

    @Test
    void findRecipientsExcludesTheCurrentUserAndMapsIdAndName() {
        SysUser bob = new SysUser();
        bob.setId(2L);
        bob.setName("鲍勃");
        when(orgReadRepository.listEnabledRecipientsExcluding(-1L, 0L, 200L)).thenReturn(List.of(bob));
        when(orgReadRepository.listEnabledRecipientsExcluding(1L, 0L, 200L)).thenReturn(List.of(bob));

        List<CarbonCopyRecipient> all = service.findRecipients(null);
        List<CarbonCopyRecipient> excluding = service.findRecipients(1L);

        assertEquals(List.of(new CarbonCopyRecipient(2L, "鲍勃")), all);
        assertEquals(List.of(new CarbonCopyRecipient(2L, "鲍勃")), excluding);
        verify(orgReadRepository).listEnabledRecipientsExcluding(-1L, 0L, 200L);
        verify(orgReadRepository).listEnabledRecipientsExcluding(1L, 0L, 200L);
    }

    @Test
    void findRecipientsForwardsTheRequestedPageWindow() {
        when(orgReadRepository.listEnabledRecipientsExcluding(1L, 200L, 10L)).thenReturn(List.of());

        assertTrue(service.findRecipients(1L, 200L, 10L).isEmpty());

        verify(orgReadRepository).listEnabledRecipientsExcluding(1L, 200L, 10L);
    }

    @Test
    void isMemberRequiresIdentityAndAnExistingGrant() {
        assertFalse(service.isMember(null, process(9L)));
        assertFalse(service.isMember(user(null), process(9L)));
        assertFalse(service.isMember(user(1L), null));
        assertFalse(service.isMember(user(1L), process(null)));

        when(processCcRepository.countActiveGrant(9L, 1L)).thenReturn(0L);
        assertFalse(service.isMember(user(1L), process(9L)));

        when(processCcRepository.countActiveGrant(9L, 1L)).thenReturn(1L);
        assertTrue(service.isMember(user(1L), process(9L)));
    }

    @Test
    void copyOnTaskCreatedIgnoresIncompleteTriggers() {
        service.copyOnTaskCreated(null);
        service.copyOnTaskCreated(new CarbonCopyTrigger("leave", "task-1", "task-1", " "));
        service.copyOnTaskCreated(new CarbonCopyTrigger("leave", "task-1", " ", "9"));
        service.copyOnTaskCreated(new CarbonCopyTrigger("leave", "task-1", "task-1", "not-a-number"));

        verify(processRepository, never()).getById(any());
    }

    @Test
    void copyOnTaskCreatedSkipsMissingProcessesAndTheApplicant() {
        when(processRepository.getById(9L)).thenReturn(null);
        service.copyOnTaskCreated(new CarbonCopyTrigger("leave", "task-1", "task-1", "9"));

        Process process = process(9L);
        process.setUserId(1L);
        when(processRepository.getById(9L)).thenReturn(process);
        when(processCcRuleRepository.listEnabledRecipientUserIds("leave", "task-1"))
                .thenReturn(List.of(1L, 2L));

        service.copyOnTaskCreated(new CarbonCopyTrigger("leave", "task-1", "task-1", "9"));

        verify(processCcRepository, times(1))
                .insertGrant(9L, 2L, "TASK", "task-1", "task-1");
    }

    private int code(org.junit.jupiter.api.function.Executable executable) {
        return assertThrows(BusinessException.class, executable).getCode();
    }

    private SysUser user(Long id) {
        SysUser user = new SysUser();
        user.setId(id);
        return user;
    }

    private Process process(Long id) {
        Process process = new Process();
        process.setId(id);
        return process;
    }
}
