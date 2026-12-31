package com.lautung.lingshu.oa.process;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 评审 OCR2 S3：加签任务 ID 命名空间与裸数字引擎任务 ID 严格区分。 */
class ProcessApprovalSupportSignTaskIdTest {

    @Test
    void parsesOnlySignNamespacedIdsAsSignTaskIds() {
        assertEquals(42L, ProcessApprovalSupport.parseSignTaskId("sign:42"));
        assertEquals(42L, ProcessApprovalSupport.parseSignTaskId("  sign:42  "));
        assertNull(ProcessApprovalSupport.parseSignTaskId("42"), "裸数字一律归引擎任务");
        assertNull(ProcessApprovalSupport.parseSignTaskId("sign:"));
        assertNull(ProcessApprovalSupport.parseSignTaskId("sign:abc"));
        assertNull(ProcessApprovalSupport.parseSignTaskId("95a6f4a4-0001-11ed-9c5f-0242ac120002"));
        assertNull(ProcessApprovalSupport.parseSignTaskId(null));
        assertEquals("sign:42", ProcessApprovalSupport.signTaskId(42L));
    }
}
