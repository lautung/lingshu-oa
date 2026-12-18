package com.lautung.lingshu.oa.audit.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.lautung.lingshu.oa.model.system.DataScope;

import java.util.Set;

/**
 * 审计日志查询的数据范围拼接（#448，ADR 0053/0057/0086）：登录日志与操作日志共用
 * 「部门集 ∪ 本人行」语义，只有列名不同（user_id / oper_id）。包内可见，Wrapper 不外泄。
 */
final class AuditDataScope {

    private AuditDataScope() {
    }

    /**
     * 查询侧只接受参数（ADR 0053）：部门集用 wrapper 的 {@code in}，本人行用 {@code eq}，
     * 两者并集用 {@code or}；空集用常量 {@code 1 = 0} 得到零行，不是全部。
     */
    static <T> void apply(LambdaQueryWrapper<T> wrapper, DataScope scope,
                          SFunction<T, ?> deptIdColumn, SFunction<T, ?> selfColumn) {
        if (scope == null || scope.isUnrestricted()) {
            return;
        }
        Set<Long> deptIds = scope.getDeptIds();
        Long selfUserId = scope.getSelfUserId();
        if (deptIds.isEmpty() && selfUserId == null) {
            wrapper.apply("1 = 0");
            return;
        }
        wrapper.and(nested -> {
            if (!deptIds.isEmpty()) {
                nested.in(deptIdColumn, deptIds);
            }
            if (selfUserId != null) {
                if (!deptIds.isEmpty()) {
                    nested.or();
                }
                nested.eq(selfColumn, selfUserId);
            }
        });
    }
}
