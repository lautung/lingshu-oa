package com.lautung.lingshu.oa.hr.application;

import com.lautung.lingshu.oa.model.hr.HrApplyStatus;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;

import java.util.Date;

/**
 * 每单据一个人事适配器（#379，ADR 0075 形状的 hr 副本）：持久化与实体映射、提交前领域校验、
 * 终态副作用、摘要文案与 VO 投影。生命周期 module 只经本端口调用，不 import 任何具体
 * 单据实体或 VO 类型——泛型参数由实现方钉死，module 不认识它们。
 *
 * <p>契约（与 {@code attendance.application.ApplyDocumentAdapter} 同，只有归属判定不同）：
 * <ul>
 *   <li>所有 CAS 方法返回影响行数；调用方（module）负责把 0 行译成 201 文案。</li>
 *   <li>{@link #load} 只按 id 读，不做范围判定；五档范围判定在 {@link #loadScoped}。</li>
 *   <li>{@link #prepareSubmit} 在提交事务内、锁定并重读单据与目标员工后执行，保证领域校验、
 *       在途防重与摘要都基于最新已提交内容。</li>
 *   <li>{@link #casMarkTerminal} 与 {@link #settleApproved} 由审批动作的事务调用，
 *       必须与回写同事务、不要自己开新事务（ADR 0067）。</li>
 * </ul>
 *
 * @param <D> 适配器自己的持久化载体（实体）
 * @param <S> 提交快照载荷（提交时要写回的领域字段）
 * @param <V> 详情投影
 */
public interface HrDocumentAdapter<D, S, V> {

    /** 业务类型（值域 {@code <域>.<单据>}，与审批回调注册同一常量）。 */
    String businessType();

    /** 单据名（错误文案前缀，如「调岗单」）。 */
    String label();

    /** 按 id 读数并把库内状态映射成枚举；不存在返回 {@code null}。 */
    HrDocumentSnapshot<D> load(Long id);

    /**
     * 锁定读（{@code FOR UPDATE}）并按 id 读数并把库内状态映射成枚举；终态 CAS 0 行后的
     * 当前读重判使用，避免 InnoDB REPEATABLE READ 旧快照误报冲突。不存在返回 {@code null}。
     */
    HrDocumentSnapshot<D> loadForUpdate(Long id);

    /**
     * 按 id 读数并做五档范围判定（部门列 = 单据上的员工部门快照，本人列 = 员工账号快照）；
     * 范围外返回 {@code null}，调用方按「<单据名>不存在」拒绝（不能靠 ID 绕过列表范围）。
     */
    HrDocumentSnapshot<D> loadScoped(Long id, DataScope scope);

    /** 插入草稿并返回新单据 id（范围外的员工按 201 拒绝）。 */
    Long insertDraft(D draft, DataScope scope);

    /** 草稿/拒绝/撤回的 CAS 更新；返回影响行数。 */
    int casUpdateDraft(Long id, D draft);

    /** 草稿的 CAS 删除（仅草稿可删）；返回影响行数。 */
    int casDeleteDraft(Long id);

    /** 提交事务内、领域校验前锁定并重读单据（锁单 → 锁员工 → 复核范围）；不存在/范围外返回 null。 */
    HrDocumentSnapshot<D> lockScopedForSubmit(Long id, DataScope scope);

    /** 提交前领域校验与快照；不可提交时按 201 命名拒绝。 */
    HrSubmitPlan<S> prepareSubmit(HrDocumentSnapshot<D> document);

    /** 审批中的 CAS：写入提交快照与状态；返回影响行数。 */
    int casMarkSubmitted(Long id, S snapshot, Date submitTime);

    /** 终态的 CAS：审批中 → {@code target}；返回影响行数。 */
    int casMarkTerminal(Long id, HrApplyStatus target, Date finishTime);

    /** 通过后的域副作用（调岗回写档案 / 离职置离职并停用账号），与终态同一事务。 */
    void settleApproved(Long id);

    /** 详情投影（已按范围校验，不含审批摘要）。 */
    V detail(Long id, DataScope scope);

    /** 把最近一条审批摘要挂到投影上。 */
    void bindApproval(V projection, BusinessApprovalSummary summary);
}
