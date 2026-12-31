package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.process.ProcessApprovalSupport.ApprovalAction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 评审 OCR2 S4：催办/自动催办目标姓名按列宽 200 截断，超长候选名单不得撑爆写库。 */
class ProcessApprovalSupportTargetNameTest {

    @Test
    void autoUrgeAndUrgeTruncateTargetNamesToColumnWidth() {
        String longNames = "张".repeat(250);
        ApprovalAction auto = ApprovalAction.autoUrge(longNames);
        assertEquals(200, auto.targetUserName().length());
        assertEquals(200, ApprovalAction.urge(longNames).targetUserName().length());
        assertTrue(ApprovalAction.autoUrge("张三、李四").targetUserName().equals("张三、李四"));
    }
}
