package com.lautung.lingshu.oa.hr.approval;

import com.lautung.lingshu.oa.hr.application.HrDocumentLifecycle;
import com.lautung.lingshu.oa.hr.application.HrTransferDocumentAdapter;
import com.lautung.lingshu.oa.model.hr.HrBusinessTypes;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallback;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * 调岗单审批回调（#379，ADR 0067）：审批终态时由 process 在动作同一事务内调用，
 * 主体只有两行——{@code businessType()} 注册与委托生命周期的终态回写。
 *
 * <p>{@code @Lazy} 注入 lifecycle：回调 bean → registry → ApprovalWriter →
 * BusinessApprovalStarter → lifecycle 会成环（先例 {@code AttendanceLeaveApprovalCallback}）。
 */
@Component
public class HrTransferApprovalCallback implements BusinessApprovalCallback {

    private final HrDocumentLifecycle lifecycle;

    private final HrTransferDocumentAdapter adapter;

    public HrTransferApprovalCallback(@Lazy HrDocumentLifecycle lifecycle,
                                      HrTransferDocumentAdapter adapter) {
        this.lifecycle = lifecycle;
        this.adapter = adapter;
    }

    @Override
    public String businessType() {
        return HrBusinessTypes.TRANSFER;
    }

    @Override
    public void onTerminal(Long businessId, BusinessApprovalOutcome outcome) {
        lifecycle.settle(adapter, businessId, outcome);
    }
}
