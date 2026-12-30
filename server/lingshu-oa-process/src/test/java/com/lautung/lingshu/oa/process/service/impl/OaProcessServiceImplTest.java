package com.lautung.lingshu.oa.process.service.impl;

import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.process.approval.ApprovalWriter;
import com.lautung.lingshu.oa.process.cc.CarbonCopyRecipient;
import com.lautung.lingshu.oa.process.cc.CarbonCopyService;
import com.lautung.lingshu.oa.process.condition.ConditionRecordReader;
import com.lautung.lingshu.oa.process.membership.ApprovalMembershipResolver;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.repository.OaProcessRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.service.OaProcessRecordService;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 转办/加签候选目标（#469 scope）：actionTargets 复用抄送选项端口时必须显式取满
 * 服务端上限（#461 review），不再落回 200 条默认窗口导致大组织静默丢人。
 */
class OaProcessServiceImplTest {

    private final OaProcessTemplateService processTemplateService = mock(OaProcessTemplateService.class);
    private final OaProcessRecordService processRecordService = mock(OaProcessRecordService.class);
    private final OaProcessRecordRepository processRecordRepository = mock(OaProcessRecordRepository.class);
    private final ApprovalMembershipResolver membershipResolver = mock(ApprovalMembershipResolver.class);
    private final ApprovalWriter approvalWriter = mock(ApprovalWriter.class);
    private final ApprovalListReader approvalListReader = mock(ApprovalListReader.class);
    private final CarbonCopyService carbonCopyService = mock(CarbonCopyService.class);
    private final OaProcessRepository processRepository = mock(OaProcessRepository.class);
    private final ConditionRecordReader conditionRecordReader = mock(ConditionRecordReader.class);

    private final OaProcessServiceImpl service = new OaProcessServiceImpl(
            processTemplateService,
            processRecordService,
            processRecordRepository,
            membershipResolver,
            approvalWriter,
            approvalListReader,
            carbonCopyService,
            processRepository,
            conditionRecordReader);

    @Test
    void actionTargetsReadsTheMaximumWindowAndKeepsTheArrayProjection() {
        Process process = new Process();
        process.setId(9L);
        process.setUserId(2L);
        when(processRepository.getById(9L)).thenReturn(process);
        List<CarbonCopyRecipient> targets = List.of(new CarbonCopyRecipient(4L, "李四"));
        when(carbonCopyService.findRecipients(2L, 0L, PageWindow.MAX_LIMIT)).thenReturn(targets);

        assertEquals(targets, service.actionTargets(9L));

        verify(carbonCopyService).findRecipients(2L, 0L, PageWindow.MAX_LIMIT);
    }
}
