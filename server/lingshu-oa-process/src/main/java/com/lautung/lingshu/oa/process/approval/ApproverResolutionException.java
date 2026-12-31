package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;

/**
 * 审批人解析失败（#602）：对外文案保持与 ADR 0069 逐字一致，同时携带内部具体原因
 * （如「指定人员不存在或已停用」），供异常清单留痕展示与排查。
 */
public class ApproverResolutionException extends BusinessException {

    private final String reason;

    public ApproverResolutionException(String message, String reason) {
        super(201, message);
        this.reason = reason;
    }

    public String reason() {
        return reason;
    }
}
