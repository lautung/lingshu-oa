package com.lautung.lingshu.oa.attendance.application;

import com.lautung.lingshu.oa.model.attendance.AttendanceApplyStatus;

/**
 * 单据最小视图（#294，ADR 0075）：生命周期 module 只认标识、申请人与状态；
 * {@code document} 是适配器自己的持久化载体，module 原样交回适配器，不解释其类型。
 */
public record DocumentSnapshot<D>(D document, Long id, Long applicantId,
                                  AttendanceApplyStatus status, Integer contentVersion) {

    public DocumentSnapshot(D document, Long id, Long applicantId, AttendanceApplyStatus status) {
        this(document, id, applicantId, status, 0);
    }
}
