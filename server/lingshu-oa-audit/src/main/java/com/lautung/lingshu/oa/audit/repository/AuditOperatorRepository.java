package com.lautung.lingshu.oa.audit.repository;

import com.lautung.lingshu.oa.audit.mapper.AuditOperatorMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 操作人快照只读入口（#448，ADR 0086）：{@link AuditOperatorMapper} 不继承 {@code BaseMapper}，
 * 用普通 {@code @Repository} 包装（不继承 {@code CrudRepository}），只暴露语义方法。
 *
 * <p>快照读模型定义在 Repository 包，避免调用方直接依赖 mapper 包的 POJO（ADR 0086 四层规则）。
 * SQL 原样保留在 Mapper 上，刻意不过滤 {@code sys_user.is_deleted}/{@code sys_dept.is_deleted}：
 * 操作日志是历史事实，写入时的操作人与部门快照不因后来删除而改变。
 */
@Repository
public class AuditOperatorRepository {

    private final AuditOperatorMapper operatorMapper;

    public AuditOperatorRepository(AuditOperatorMapper operatorMapper) {
        this.operatorMapper = operatorMapper;
    }

    /** 按用户 id 取写入时的姓名、部门 id 与部门名；用户不存在返回空。 */
    public Optional<OperatorSnapshot> findOperatorSnapshot(Long userId) {
        return Optional.ofNullable(operatorMapper.findOperatorSnapshot(userId))
                .map(row -> new OperatorSnapshot(row.getUserName(), row.getDeptId(), row.getDeptName()));
    }

    /** 写入时操作人快照读模型。 */
    public record OperatorSnapshot(String userName, Long deptId, String deptName) {
    }
}
