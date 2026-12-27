package com.lautung.lingshu.oa.auth.archive;

import java.util.Collection;
import java.util.Set;

/**
 * 人事档案的只读引用端口（#376，ADR 0071）：回答「用户是否绑定未删除档案」
 * 「部门/岗位是否被未删除档案引用」。auth 不依赖 hr，由 hr 模块提供实现 bean；
 * 端口缺席（如 hr 未装配）时一律按「无档案/无引用」处理，既有行为不变。
 *
 * <p>注入方用 {@code ObjectProvider} + {@link EmployeeArchivePorts#resolve} 取端口，
 * 避免依赖 bean 注册顺序或 {@code @ConditionalOnMissingBean} 的装配时机。
 */
public interface EmployeeArchivePort {

    /** 该账号是否绑定了一张未删除的员工档案。 */
    boolean hasArchive(Long userId);

    /** 批量判断哪些账号绑定了未删除的员工档案（#474）：消除批量删用户时的逐 user 查库。 */
    Set<Long> findArchivedUserIds(Collection<Long> userIds);

    /** 该部门是否被任一未删除档案引用（作为当前任职部门）。 */
    boolean isDeptReferenced(Long deptId);

    /** 该岗位是否被任一未删除档案引用（作为当前主岗位）。 */
    boolean isPostReferenced(Long postId);
}
