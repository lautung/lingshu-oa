package com.lautung.lingshu.oa.hr.application;

import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.hr.HrApplyStatus;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.process.business.BusinessApprovalStarter;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalStart;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 人事单据生命周期 module 单测（#379，ADR 0075）：形状抄请假/加班的
 * {@code DocumentLifecycle}（hr 不依赖 attendance，故在 hr 内复制），差异只有三处——
 * 申请人归属改成「目标员工落在五档数据范围内」，发起人是人事操作员，状态枚举换成
 * {@link HrApplyStatus}。
 *
 * <p>module 的接口就是测试面：草稿 CAS 顺序、提交快照与摘要、同键重放、事务边界与
 * 「冲突重读在事务外」、终态同值 no-op / 异值冲突 / CAS 0 行重读、状态迁移表。用假适配器
 * 驱动，不启动 Spring 上下文；记录型事务管理器在回滚时复原假适配器的单据状态。
 */
class HrDocumentLifecycleTest {

    private static final long OPERATOR = 37901L;

    private static final DataScope ALL = DataScope.unrestricted();

    private final List<String> events = new ArrayList<>();

    private final FakeAdapter adapter = new FakeAdapter();

    private final RecordingTransactionManager transactions = new RecordingTransactionManager();

    private final BusinessApprovalStarter approvalStarter = mock(BusinessApprovalStarter.class);

    private final BusinessApprovalReader approvalReader = mock(BusinessApprovalReader.class);

    private final SysUserService userService = mock(SysUserService.class);

    private final HrDocumentLifecycle lifecycle;

    HrDocumentLifecycleTest() {
        transactions.onRollback = adapter::rollback;
        lifecycle = new HrDocumentLifecycle(approvalStarter, approvalReader, userService, transactions);
    }

    @BeforeEach
    void setUp() {
        events.clear();
        adapter.reset();
        when(userService.getById(OPERATOR)).thenReturn(user(OPERATOR, "人事操作员"));
        when(approvalStarter.start(any())).thenAnswer(invocation -> {
            events.add("start");
            return null;
        });
        // Mockito 对包装类型返回 0 而不是 null：显式钉住「没有在途提交」的默认读。
        when(approvalReader.inFlightSubmissionProcessId(any(), any(), any(), any()))
                .thenReturn(null);
    }

    // ------------------------------------------------------------ 草稿编排

    @Test
    void saveDraftInsertsThenBindsLatestApprovalSummary() {
        BusinessApprovalSummary summary =
                new BusinessApprovalSummary(7L, 1, "审批人", "等待审批", new Date(), null);
        when(approvalReader.latestSummary("fake.hr", 1L)).thenReturn(summary);

        String projection = lifecycle.saveDraft(adapter, new FakeDocument(0L, null), ALL);

        assertEquals("detail:1:DRAFT", projection);
        assertSame(summary, adapter.boundSummary);
        assertEquals(List.of("insert", "bind"), events);
    }

    @Test
    void updateDraftRequiresScopeThenEditabilityThenCas() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);

        String projection = lifecycle.updateDraft(adapter, id, new FakeDocument(id, null), ALL);

        assertEquals("detail:" + id + ":DRAFT", projection);
        assertEquals("改了内容", adapter.store.get(id).payload);

        BusinessException outOfScope = assertThrows(BusinessException.class,
                () -> lifecycle.updateDraft(adapter, id, new FakeDocument(id, null), adapter.hidden()));
        assertEquals("假单据不存在", outOfScope.getMessage());

        long submitted = adapter.seed(10L, HrApplyStatus.SUBMITTED);
        events.clear();
        BusinessException locked = assertThrows(BusinessException.class,
                () -> lifecycle.updateDraft(adapter, submitted, new FakeDocument(submitted, null), ALL));
        assertEquals("假单据当前状态不能修改", locked.getMessage());
        assertFalse(events.contains("cas:update"));
    }

    @Test
    void updateAndDeleteTranslateZeroCasRowsIntoRefreshMessage() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);

        adapter.forcedUpdateRows = 0;
        BusinessException updateConflict = assertThrows(BusinessException.class,
                () -> lifecycle.updateDraft(adapter, id, new FakeDocument(id, null), ALL));
        assertEquals("单据状态已变化，请刷新后重试", updateConflict.getMessage());

        adapter.forcedDeleteRows = 0;
        BusinessException deleteConflict = assertThrows(BusinessException.class,
                () -> lifecycle.removeDraft(adapter, id, ALL));
        assertEquals("单据状态已变化，请刷新后重试", deleteConflict.getMessage());

        adapter.forcedDeleteRows = -1;
        lifecycle.removeDraft(adapter, id, ALL);
        assertFalse(adapter.store.containsKey(id));
    }

    // ------------------------------------------------------------ 提交流程

    @Test
    void submitWritesSnapshotAndSummaryInsideOneTransactionThenStartsApproval() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);

        String projection = lifecycle.submit(adapter, id, "  key-1  ", OPERATOR, ALL);

        assertEquals("detail:" + id + ":SUBMITTED", projection);
        assertEquals("snapshot", adapter.store.get(id).payload);
        assertEquals(List.of("load-scoped:" + id, "tx:begin", "lock-scoped:" + id, "prepare",
                "cas:submit", "start", "tx:commit", "bind"), events);

        ArgumentCaptor<BusinessApprovalStart> command =
                ArgumentCaptor.forClass(BusinessApprovalStart.class);
        verify(approvalStarter).start(command.capture());
        assertEquals("fake.hr", command.getValue().businessType());
        assertEquals(id, command.getValue().businessId());
        assertEquals("key-1", command.getValue().idempotencyKey());
        assertEquals("假单据摘要", command.getValue().summaryText());
        // 发起人是人事操作员，不是单据上的员工。
        assertEquals(OPERATOR, command.getValue().applicant().getId());
        assertEquals("人事操作员", command.getValue().applicant().getName());
    }

    @Test
    void submitReplaysInFlightSameKeyWithoutTouchingDocument() {
        long id = adapter.seed(10L, HrApplyStatus.SUBMITTED);
        when(approvalReader.inFlightSubmissionProcessId("fake.hr", id, OPERATOR, "key-1"))
                .thenReturn(55L);

        String projection = lifecycle.submit(adapter, id, "key-1", OPERATOR, ALL);

        assertEquals("detail:" + id + ":SUBMITTED", projection);
        assertEquals(List.of("load-scoped:" + id, "bind"), events);
        verifyNoInteractions(approvalStarter);
    }

    @Test
    void submitRejectsInFlightDocumentWithoutMatchingKey() {
        long id = adapter.seed(10L, HrApplyStatus.SUBMITTED);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> lifecycle.submit(adapter, id, "key-2", OPERATOR, ALL));

        assertEquals("单据已在审批中", rejected.getMessage());
        verifyNoInteractions(approvalStarter);
    }

    @Test
    void submitRejectsApprovedDocumentAndBlankKey() {
        long approved = adapter.seed(10L, HrApplyStatus.APPROVED);

        BusinessException terminal = assertThrows(BusinessException.class,
                () -> lifecycle.submit(adapter, approved, "key-1", OPERATOR, ALL));
        assertEquals("单据已通过，不能重新提交", terminal.getMessage());

        long draft = adapter.seed(10L, HrApplyStatus.DRAFT);
        BusinessException blank = assertThrows(BusinessException.class,
                () -> lifecycle.submit(adapter, draft, "   ", OPERATOR, ALL));
        assertEquals("提交标识不能为空", blank.getMessage());
        assertFalse(events.contains("prepare"));
    }

    @Test
    void submitConflictRollsBackBeforeReReadingOutsideTransaction() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);
        adapter.keepCommittedOnRollback = true;
        when(approvalStarter.start(any())).thenAnswer(invocation -> {
            events.add("start");
            throw new DuplicateKeyException("uk_oa_process_idempotency_key");
        });
        when(approvalReader.inFlightSubmissionProcessId("fake.hr", id, OPERATOR, "key-1"))
                .thenAnswer(invocation -> {
                    events.add("read:inflight");
                    return 42L;
                });

        String projection = lifecycle.submit(adapter, id, "key-1", OPERATOR, ALL);

        assertEquals("detail:" + id + ":SUBMITTED", projection);
        int rollback = events.indexOf("tx:rollback");
        int reRead = events.indexOf("read:inflight");
        assertTrue(rollback >= 0, "冲突必须回滚提交事务");
        assertTrue(reRead > rollback, "冲突重读必须在事务回滚之后（事务外）");
    }

    @Test
    void submitConflictWithFinishedOrForeignKeyIsNamedRejection() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);
        when(approvalStarter.start(any())).thenAnswer(invocation -> {
            events.add("start");
            throw new DuplicateKeyException("uk_oa_process_idempotency_key");
        });

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> lifecycle.submit(adapter, id, "old-key", OPERATOR, ALL));

        assertEquals("提交标识已被使用", rejected.getMessage());
        assertEquals(HrApplyStatus.DRAFT, adapter.store.get(id).status, "拒绝后单据保持可编辑");
    }

    @Test
    void submitCasZeroInsideTransactionRollsBackWithoutStartingApproval() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);
        adapter.forcedSubmitRows = 0;

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> lifecycle.submit(adapter, id, "key-1", OPERATOR, ALL));

        assertEquals("单据状态已变化，请刷新后重试", conflict.getMessage());
        assertEquals(HrApplyStatus.DRAFT, adapter.store.get(id).status);
        assertTrue(events.contains("tx:rollback"));
        verify(approvalStarter, never()).start(any());
    }

    @Test
    void submitPreparesFromLockedRereadSnapshotInsteadOfPreflightSnapshot() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);
        adapter.store.get(id).payload = "旧草稿";
        // 模拟并发改草稿：预检读到旧内容，事务内锁定重读时必须拿到改后的新内容。
        adapter.onLock = () -> adapter.store.get(id).payload = "并发改后的草稿";

        lifecycle.submit(adapter, id, "key-1", OPERATOR, ALL);

        assertEquals("并发改后的草稿", adapter.preparedPayload);
        assertEquals(List.of("load-scoped:" + id, "tx:begin", "lock-scoped:" + id, "prepare",
                "cas:submit", "start", "tx:commit", "bind"), events);
    }

    @Test
    void submitReplaysInFlightSameKeyDiscoveredAtLockTime() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);
        adapter.onLock = () -> adapter.store.get(id).status = HrApplyStatus.SUBMITTED;
        when(approvalReader.inFlightSubmissionProcessId("fake.hr", id, OPERATOR, "key-1"))
                .thenReturn(55L);

        String projection = lifecycle.submit(adapter, id, "key-1", OPERATOR, ALL);

        assertEquals("detail:" + id + ":SUBMITTED", projection);
        assertFalse(events.contains("prepare"));
        assertFalse(events.contains("start"));
        verifyNoInteractions(approvalStarter);
    }

    @Test
    void submitRejectsWhenLockedStatusIsNoLongerSubmittable() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);
        adapter.onLock = () -> adapter.store.get(id).status = HrApplyStatus.SUBMITTED;

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> lifecycle.submit(adapter, id, "key-1", OPERATOR, ALL));

        assertEquals("单据已在审批中", rejected.getMessage());
        assertFalse(events.contains("prepare"));
        assertTrue(events.contains("tx:rollback"));
        verifyNoInteractions(approvalStarter);
    }

    @Test
    void submitRejectsWhenLockedDocumentDisappeared() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);
        adapter.onLock = () -> adapter.store.remove(id);

        BusinessException rejected = assertThrows(BusinessException.class,
                () -> lifecycle.submit(adapter, id, "key-1", OPERATOR, ALL));

        assertEquals("假单据不存在", rejected.getMessage());
        assertFalse(events.contains("prepare"));
        verifyNoInteractions(approvalStarter);
    }

    // ------------------------------------------------------------ 终态仲裁

    @Test
    void terminalSameValueIsNoOpWithoutCasOrSideEffect() {
        long id = adapter.seed(10L, HrApplyStatus.APPROVED);

        lifecycle.settle(adapter, id, BusinessApprovalOutcome.APPROVED);

        assertEquals(List.of("load:" + id), events);
        assertEquals(HrApplyStatus.APPROVED, adapter.store.get(id).status);
    }

    @Test
    void terminalDifferentValueOnNonSubmittedDocumentIsConflict() {
        long id = adapter.seed(10L, HrApplyStatus.DRAFT);

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> lifecycle.settle(adapter, id, BusinessApprovalOutcome.APPROVED));

        assertEquals("假单据终态冲突", conflict.getMessage());
        assertEquals(List.of("load:" + id), events);
    }

    @Test
    void terminalCasZeroRereadsAndAcceptsTheWinningSameStatus() {
        long id = adapter.seed(10L, HrApplyStatus.SUBMITTED);
        adapter.forcedTerminalRows = 0;
        adapter.forceLoad(HrApplyStatus.SUBMITTED);
        adapter.forceLoadForUpdate(HrApplyStatus.REJECTED);

        lifecycle.settle(adapter, id, BusinessApprovalOutcome.REJECTED);

        assertEquals(List.of("load:" + id, "cas:terminal:REJECTED", "loadForUpdate:" + id),
                events);
        assertFalse(adapter.settled.contains(id));
    }

    @Test
    void terminalCasZeroUsesLockingCurrentReadEvenWhenPlainLoadSeesStaleSnapshot() {
        long id = adapter.seed(10L, HrApplyStatus.SUBMITTED);
        adapter.forcedTerminalRows = 0;
        // 模拟 InnoDB REPEATABLE READ：普通 load 一直看到旧 Read View（SUBMITTED），
        // 只有 loadForUpdate 当前读看到对手已提交的 APPROVED。
        adapter.forceLoad(HrApplyStatus.SUBMITTED);
        adapter.forceLoad(HrApplyStatus.SUBMITTED);
        adapter.forceLoadForUpdate(HrApplyStatus.APPROVED);

        lifecycle.settle(adapter, id, BusinessApprovalOutcome.APPROVED);

        assertEquals(List.of("load:" + id, "cas:terminal:APPROVED", "loadForUpdate:" + id),
                events);
        assertFalse(adapter.settled.contains(id));
    }

    @Test
    void terminalCasZeroRereadWithAnotherStatusIsConflict() {
        long id = adapter.seed(10L, HrApplyStatus.SUBMITTED);
        adapter.forcedTerminalRows = 0;
        adapter.forceLoad(HrApplyStatus.SUBMITTED);
        adapter.forceLoadForUpdate(HrApplyStatus.APPROVED);

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> lifecycle.settle(adapter, id, BusinessApprovalOutcome.REJECTED));

        assertEquals("假单据终态冲突", conflict.getMessage());
    }

    @Test
    void approvedTerminalWritesStatusThenDomainSideEffect() {
        long id = adapter.seed(10L, HrApplyStatus.SUBMITTED);

        lifecycle.settle(adapter, id, BusinessApprovalOutcome.APPROVED);

        assertEquals(HrApplyStatus.APPROVED, adapter.store.get(id).status);
        assertEquals(List.of("load:" + id, "cas:terminal:APPROVED", "settle:approved"), events);
    }

    @Test
    void terminalParamValidationAndMissingDocument() {
        long id = adapter.seed(10L, HrApplyStatus.SUBMITTED);

        BusinessException incomplete = assertThrows(BusinessException.class,
                () -> lifecycle.settle(adapter, null, BusinessApprovalOutcome.APPROVED));
        assertEquals("假单据终态回写参数不完整", incomplete.getMessage());

        BusinessException noOutcome = assertThrows(BusinessException.class,
                () -> lifecycle.settle(adapter, id, null));
        assertEquals("假单据终态回写参数不完整", noOutcome.getMessage());

        BusinessException missing = assertThrows(BusinessException.class,
                () -> lifecycle.settle(adapter, 999L, BusinessApprovalOutcome.APPROVED));
        assertEquals("假单据不存在", missing.getMessage());
    }

    // ------------------------------------------------------------ 状态表

    @Test
    void statusTableIsTheSingleOwnerOfCodesAndTransitions() {
        assertEquals(0, HrApplyStatus.DRAFT.code());
        assertEquals(1, HrApplyStatus.SUBMITTED.code());
        assertEquals(2, HrApplyStatus.APPROVED.code());
        assertEquals(-1, HrApplyStatus.REJECTED.code());
        assertEquals(-2, HrApplyStatus.WITHDRAWN.code());
        assertEquals(List.of(0, -1, -2), HrApplyStatus.submittableCodes());

        for (HrApplyStatus status : HrApplyStatus.values()) {
            assertEquals(status, HrApplyStatus.fromCode(status.code()));
            assertEquals(status.isSubmittable(), status.isEditable());
            assertEquals(status == HrApplyStatus.DRAFT, status.isDeletable());
            boolean submittable = status == HrApplyStatus.DRAFT
                    || status == HrApplyStatus.REJECTED
                    || status == HrApplyStatus.WITHDRAWN;
            assertEquals(submittable, status.isSubmittable(), status.name());
        }
        assertNull(HrApplyStatus.fromCode(99));
        assertNull(HrApplyStatus.fromCode(null));
    }

    @Test
    void removeDraftRejectsRejectedAndWithdrawnDocuments() {
        long rejected = adapter.seed(10L, HrApplyStatus.REJECTED);
        long withdrawn = adapter.seed(10L, HrApplyStatus.WITHDRAWN);

        BusinessException rejEx = assertThrows(BusinessException.class,
                () -> lifecycle.removeDraft(adapter, rejected, ALL));
        assertEquals("仅草稿状态的假单据允许删除", rejEx.getMessage());

        BusinessException wdEx = assertThrows(BusinessException.class,
                () -> lifecycle.removeDraft(adapter, withdrawn, ALL));
        assertEquals("仅草稿状态的假单据允许删除", wdEx.getMessage());
    }

    @Test
    void statusFilterAcceptsKnownCodesAndRejectsUnknown() {
        lifecycle.validateStatusFilter(null);
        for (HrApplyStatus status : HrApplyStatus.values()) {
            lifecycle.validateStatusFilter(status.code());
        }

        BusinessException invalid = assertThrows(BusinessException.class,
                () -> lifecycle.validateStatusFilter(-3));
        assertEquals("单据状态不合法", invalid.getMessage());
    }

    private static SysUser user(long id, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setName(name);
        user.setUsername("t379-" + id);
        return user;
    }

    // ------------------------------------------------------------ 假适配器与记录型事务

    /** 假单据：适配器自己的持久化载荷，module 只经 {@link HrDocumentSnapshot} 看它。 */
    private static final class FakeDocument {

        private final long employeeId;

        private HrApplyStatus status;

        private String payload;

        FakeDocument(long employeeId, HrApplyStatus status) {
            this.employeeId = employeeId;
            this.status = status;
        }
    }

    private record FakeSnapshot(String value) {
    }

    private final class FakeAdapter
            implements HrDocumentAdapter<FakeDocument, FakeSnapshot, String> {

        private final Map<Long, FakeDocument> store = new LinkedHashMap<>();

        private final Deque<HrApplyStatus> forcedLoads = new ArrayDeque<>();

        private final Deque<HrApplyStatus> forcedLoadForUpdates = new ArrayDeque<>();

        private final List<Long> settled = new ArrayList<>();

        private BusinessApprovalSummary boundSummary;

        private long nextId = 1L;

        private int forcedUpdateRows = -1;

        private int forcedDeleteRows = -1;

        private int forcedSubmitRows = -1;

        private int forcedTerminalRows = -1;

        private boolean keepCommittedOnRollback;

        private Map<Long, HrApplyStatus> rollbackSnapshot;

        private Runnable onLock;

        private String preparedPayload;

        void reset() {
            store.clear();
            forcedLoads.clear();
            forcedLoadForUpdates.clear();
            settled.clear();
            boundSummary = null;
            nextId = 1L;
            forcedUpdateRows = -1;
            forcedDeleteRows = -1;
            forcedSubmitRows = -1;
            forcedTerminalRows = -1;
            keepCommittedOnRollback = false;
            onLock = null;
            preparedPayload = null;
        }

        DataScope hidden() {
            return DataScope.of(java.util.Set.of(-1L), null);
        }

        long seed(long employeeId, HrApplyStatus status) {
            long id = nextId++;
            store.put(id, new FakeDocument(employeeId, status));
            return id;
        }

        void rollback() {
            if (keepCommittedOnRollback) {
                return;
            }
            if (rollbackSnapshot != null) {
                store.clear();
                rollbackSnapshot.forEach((id, status) -> {
                    FakeDocument document = new FakeDocument(0L, status);
                    store.put(id, document);
                });
            }
        }

        void forceLoad(HrApplyStatus status) {
            forcedLoads.add(status);
        }

        void forceLoadForUpdate(HrApplyStatus status) {
            forcedLoadForUpdates.add(status);
        }

        @Override
        public String businessType() {
            return "fake.hr";
        }

        @Override
        public String label() {
            return "假单据";
        }

        @Override
        public HrDocumentSnapshot<FakeDocument> load(Long id) {
            events.add("load:" + id);
            FakeDocument document = store.get(id);
            if (document == null) {
                return null;
            }
            HrApplyStatus status = forcedLoads.isEmpty() ? document.status : forcedLoads.poll();
            return new HrDocumentSnapshot<>(document, id, status);
        }

        @Override
        public HrDocumentSnapshot<FakeDocument> loadForUpdate(Long id) {
            events.add("loadForUpdate:" + id);
            FakeDocument document = store.get(id);
            if (document == null) {
                return null;
            }
            HrApplyStatus status = forcedLoadForUpdates.isEmpty()
                    ? document.status : forcedLoadForUpdates.poll();
            return new HrDocumentSnapshot<>(document, id, status);
        }

        @Override
        public HrDocumentSnapshot<FakeDocument> loadScoped(Long id, DataScope scope) {
            events.add("load-scoped:" + id);
            if (scope != null && !scope.isUnrestricted()) {
                return null;
            }
            FakeDocument document = store.get(id);
            if (document == null) {
                return null;
            }
            HrApplyStatus status = forcedLoads.isEmpty() ? document.status : forcedLoads.poll();
            return new HrDocumentSnapshot<>(document, id, status);
        }

        @Override
        public Long insertDraft(FakeDocument draft, DataScope scope) {
            events.add("insert");
            long id = seed(draft.employeeId, HrApplyStatus.DRAFT);
            store.get(id).payload = draft.payload;
            return id;
        }

        @Override
        public int casUpdateDraft(Long id, FakeDocument draft) {
            events.add("cas:update");
            if (forcedUpdateRows >= 0) {
                return forcedUpdateRows;
            }
            FakeDocument document = store.get(id);
            if (document == null || !document.status.isEditable()) {
                return 0;
            }
            document.payload = "改了内容";
            return 1;
        }

        @Override
        public int casDeleteDraft(Long id) {
            events.add("cas:delete");
            if (forcedDeleteRows >= 0) {
                return forcedDeleteRows;
            }
            FakeDocument document = store.get(id);
            if (document == null || !document.status.isDeletable()) {
                return 0;
            }
            store.remove(id);
            return 1;
        }

        @Override
        public HrDocumentSnapshot<FakeDocument> lockScopedForSubmit(Long id, DataScope scope) {
            events.add("lock-scoped:" + id);
            if (onLock != null) {
                onLock.run();
            }
            if (scope != null && !scope.isUnrestricted()) {
                return null;
            }
            FakeDocument document = store.get(id);
            if (document == null) {
                return null;
            }
            HrApplyStatus status = forcedLoads.isEmpty() ? document.status : forcedLoads.poll();
            return new HrDocumentSnapshot<>(document, id, status);
        }

        @Override
        public HrSubmitPlan<FakeSnapshot> prepareSubmit(HrDocumentSnapshot<FakeDocument> document) {
            events.add("prepare");
            preparedPayload = document.document().payload;
            return new HrSubmitPlan<>(new FakeSnapshot("snapshot"), "假单据摘要");
        }

        @Override
        public int casMarkSubmitted(Long id, FakeSnapshot snapshot, Date submitTime) {
            events.add("cas:submit");
            if (forcedSubmitRows >= 0) {
                return forcedSubmitRows;
            }
            FakeDocument document = store.get(id);
            if (document == null || !document.status.isSubmittable()) {
                return 0;
            }
            rollbackSnapshot = new LinkedHashMap<>();
            store.forEach((key, value) -> rollbackSnapshot.put(key, value.status));
            document.status = HrApplyStatus.SUBMITTED;
            document.payload = snapshot.value();
            return 1;
        }

        @Override
        public int casMarkTerminal(Long id, HrApplyStatus target, Date finishTime) {
            events.add("cas:terminal:" + target);
            if (forcedTerminalRows >= 0) {
                return forcedTerminalRows;
            }
            FakeDocument document = store.get(id);
            if (document == null || document.status != HrApplyStatus.SUBMITTED) {
                return 0;
            }
            document.status = target;
            return 1;
        }

        @Override
        public void settleApproved(Long id) {
            events.add("settle:approved");
            settled.add(id);
        }

        @Override
        public String detail(Long id, DataScope scope) {
            return "detail:" + id + ":" + store.get(id).status;
        }

        @Override
        public void bindApproval(String projection, BusinessApprovalSummary summary) {
            events.add("bind");
            boundSummary = summary;
        }
    }

    /** 记录型事务管理器：只记 begin/commit/rollback，回滚时通知假适配器复原。 */
    private final class RecordingTransactionManager implements PlatformTransactionManager {

        private Runnable onRollback = () -> {
        };

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            events.add("tx:begin");
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            events.add("tx:commit");
        }

        @Override
        public void rollback(TransactionStatus status) {
            events.add("tx:rollback");
            onRollback.run();
        }
    }
}
