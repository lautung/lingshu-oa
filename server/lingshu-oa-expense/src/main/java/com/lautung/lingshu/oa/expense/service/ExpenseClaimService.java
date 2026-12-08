package com.lautung.lingshu.oa.expense.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimSaveRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimUpdateRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;

/**
 * 我的报销单服务（#384，ADR 0072）：个人面全部读写，构造上只读本人。
 *
 * <p>提交（发起审批）归 #385；本服务只管草稿/拒绝/撤回态的新建、编辑与删除。
 */
public interface ExpenseClaimService {

    /** 我的报销单分页（只读本人，按状态可选过滤）。 */
    IPage<ExpenseClaimVo> page(Page<ExpenseClaimVo> page, Long applicantId, ExpenseClaimQueryVo query);

    /** 我的报销单详情（单头 + 明细 + 发票 + 审批摘要与历史）。 */
    ExpenseClaimVo detail(Long applicantId, Long id);

    /** 新建草稿（全量明细/发票），返回详情。 */
    ExpenseClaimVo saveDraft(Long applicantId, ExpenseClaimSaveRequest request);

    /** 修改草稿/拒绝/撤回（全量替换明细与发票），返回详情。 */
    ExpenseClaimVo updateDraft(Long applicantId, ExpenseClaimUpdateRequest request);

    /** 删除草稿（仅 status = 0）：连带软删明细/发票与其业务附件，并释放无引用对象。 */
    void removeDraft(Long applicantId, Long id);

    /** 提交（发起审批）：草稿/拒绝/撤回 → 审批中，带客户端幂等键（#385）。 */
    ExpenseClaimVo submit(Long applicantId, Long id, String idempotencyKey);
}
