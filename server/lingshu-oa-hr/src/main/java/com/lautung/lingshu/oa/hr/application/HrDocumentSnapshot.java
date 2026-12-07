package com.lautung.lingshu.oa.hr.application;

import com.lautung.lingshu.oa.model.hr.HrApplyStatus;

/**
 * 人事单据最小视图（#379，ADR 0075 形状的 hr 副本）：生命周期 module 只认标识、单据载体与
 * 状态；{@code document} 是适配器自己的持久化载体，module 原样交回适配器，不解释其类型。
 *
 * <p>与请假/加班的 {@code DocumentSnapshot} 的差异只有一处：HR 单据的「归属」不是申请人
 * 本人，而是目标员工落在发起人的五档数据范围内（判定在适配器的 {@code loadScoped}），
 * 所以这里不带 {@code applicantId}。
 */
public record HrDocumentSnapshot<D>(D document, Long id, HrApplyStatus status) {
}
