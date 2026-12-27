package com.lautung.lingshu.oa.expense.application;

import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;

import java.util.Date;

/**
 * 报销单提交方端口（#385，ADR 0075 形状的 expense 副本但收成具体类型——本域只有一种单据，
 * 泛型只会换来强转）。生命周期 module 只经本端口调用，不 import 具体 VO。
 *
 * <p>契约：
 * <ul>
 *   <li>所有 CAS 方法返回影响行数；调用方（module）负责把 0 行译成 201 文案。</li>
 *   <li>{@link #load} 只按 id 读，不做归属判定；{@link #loadOwn} 校验申请人 == 当前用户，
 *       非本人按「报销单不存在」拒绝。</li>
 *   <li>{@link #loadForUpdate} 是锁定读（{@code FOR UPDATE}）：终态回写的事务内首条 DB 查询
 *       与 CAS 0 行后的当前读重判都走它，避免 InnoDB REPEATABLE READ 旧快照误判。</li>
 *   <li>{@link #prepareSubmit} 在提交事务内执行：重新快照部门、复核明细与发票，收集待快照的
 *       发票附件 id，并给出摘要文案。</li>
 *   <li>{@link #casMarkTerminal} 由审批动作的事务调用，必须与回写同事务（ADR 0067）。</li>
 * </ul>
 */
public interface ExpenseSubmitter {

    /** 业务类型（值域 {@code <域>.<单据>}）。 */
    String businessType();

    /** 按 id 读数并把库内状态映射成枚举；不存在返回 {@code null}。 */
    ExpenseSubmitSnapshot load(Long id);

    /**
     * 锁定读（{@code SELECT ... FOR UPDATE}）单头行并把库内状态映射成枚举；不存在返回
     * {@code null}。终态回写要求它作为事务内首条 DB 查询，并在 CAS 0 行后用它做当前读重判。
     */
    ExpenseSubmitSnapshot loadForUpdate(Long id);

    /** 加载本人单据：不存在或非本人一律「报销单不存在」。 */
    ExpenseSubmitSnapshot loadOwn(Long applicantId, Long id);

    /**
     * 提交事务内的锁定读（#398 HIGH-3）：{@code SELECT ... FOR UPDATE} 单头行并重读，必须是
     * 该 {@code REQUIRES_NEW} 事务里的<em>第一条 DB 语句</em>——先做普通读会让 InnoDB
     * {@code REPEATABLE READ} 提前定格读视图，后续明细/发票读到的是并发改草稿之前的旧快照。
     *
     * <p>与 {@link #loadOwn} 同一归属口径：不存在、非本人、已软删一律「报销单不存在」。
     */
    ExpenseSubmitSnapshot lockOwnForSubmit(Long applicantId, Long id);

    /** 提交前领域校验与快照；不可提交时按 201 命名拒绝。 */
    ExpenseSubmitPlan prepareSubmit(ExpenseSubmitSnapshot document);

    /** 审批中的 CAS：写入提交快照（部门/合计/时间）与状态；返回影响行数。 */
    int casMarkSubmitted(Long id, ExpenseClaim snapshot, Date submitTime);

    /** 终态的 CAS：审批中 → {@code target}；返回影响行数。 */
    int casMarkTerminal(Long id, ExpenseClaimStatus target, Date finishTime);
}
