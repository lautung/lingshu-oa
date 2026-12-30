package com.lautung.lingshu.oa.process.condition;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessConditionRecord;
import com.lautung.lingshu.oa.process.design.condition.ConditionDecisionEngine;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.repository.OaProcessConditionRecordRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessTemplateRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 判断记录写入前容量校验（review #587）：序列化内容超上限时 201 明确拒绝且不落库。 */
class ConditionRecordRecorderTest {

    private static final ConditionNodeRules RULES = new ConditionNodeRules(
            "cond_1", "金额分流",
            List.of(new ConditionNodeRules.ConditionBranch("branch_1", "大额",
                    List.of(new ConditionNodeRules.ConditionGroup(List.of(
                            new ConditionNodeRules.ConditionRule("reason", "CONTAINS", "needle", "")))))),
            "cond_1_default");

    private static ConditionDecisionEngine.Decision decision(boolean matched) {
        return new ConditionDecisionEngine.Decision(
                matched ? "branch_1" : "cond_1_default",
                !matched,
                List.of(new ConditionDecisionEngine.BranchEvaluation(
                        "branch_1", "大额", matched)),
                List.of(new ConditionDecisionEngine.RuleEvaluation(
                        "cond_1", 0, "reason", matched)));
    }

    private static ConditionSnapshot snapshot(String value, String label) {
        return new ConditionSnapshot(Map.of(
                "reason", new ConditionSnapshot.Field("reason", label, ConditionFieldType.TEXT, value)));
    }

    private static ConditionRecordRecorder recorder(OaProcessConditionRecordRepository records) {
        OaProcessRepository processes = mock(OaProcessRepository.class);
        Process process = new Process();
        process.setId(88L);
        process.setProcessTemplateId(9L);
        when(processes.getById(88L)).thenReturn(process);
        OaProcessTemplateRepository templates = mock(OaProcessTemplateRepository.class);
        when(records.existsByProcessIdAndConditionNodeId(88L, "cond_1")).thenReturn(false);
        return new ConditionRecordRecorder(records, processes, templates);
    }

    @Test
    void oversizedSerializedFieldValuesAreRejectedBeforeAnyWrite() {
        OaProcessConditionRecordRepository records = mock(OaProcessConditionRecordRepository.class);
        ConditionRecordRecorder recorder = recorder(records);
        String huge = "needle" + "x".repeat(1_100_000);

        BusinessException failure = assertThrows(BusinessException.class,
                () -> recorder.record("88", RULES, snapshot(huge, "超长事由"), decision(true)));
        assertEquals(201, failure.getCode());
        assertTrue(failure.getMsg().contains("大小上限"), failure.getMsg());
        verify(records, never()).save(any(ProcessConditionRecord.class));
    }

    @Test
    void largeButBoundedRecordIsPersistedAsJson() {
        OaProcessConditionRecordRepository records = mock(OaProcessConditionRecordRepository.class);
        ConditionRecordRecorder recorder = recorder(records);
        String reason = "needle" + "x".repeat(65_480 - 6);
        ArgumentCaptor<ProcessConditionRecord> saved = ArgumentCaptor.forClass(ProcessConditionRecord.class);

        recorder.record("88", RULES, snapshot(reason, "超长字段标题"), decision(true));

        verify(records).save(saved.capture());
        ProcessConditionRecord record = saved.getValue();
        assertEquals(88L, record.getProcessId());
        assertEquals("cond_1", record.getConditionNodeId());
        assertEquals("branch_1", record.getSelectedBranchId());
        assertTrue(record.getFieldValues().contains(reason), "大文本字段值应完整保留");
        assertTrue(record.getEvaluations().contains("branch_1"));
    }
}
