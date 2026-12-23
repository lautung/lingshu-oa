package com.lautung.lingshu.oa.audit.repository;

import com.lautung.lingshu.oa.audit.mapper.LoginUserSnapshotMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 登录用户快照只读入口（#448，ADR 0086）：{@link LoginUserSnapshotMapper} 不继承
 * {@code BaseMapper}，用普通 {@code @Repository} 包装（不继承 {@code CrudRepository}），
 * 只暴露语义方法。
 *
 * <p>快照读模型定义在 Repository 包，避免调用方直接依赖 mapper 包的 POJO（ADR 0086 四层规则）。
 * SQL 原样保留在 Mapper 上，按当前登录账号语义过滤 {@code u.is_deleted = 0} 且 {@code LIMIT 1}；
 * 与 {@link AuditOperatorRepository} 的历史快照语义不同，两者不合并。
 */
@Repository
public class LoginUserSnapshotRepository {

    private final LoginUserSnapshotMapper snapshotMapper;

    public LoginUserSnapshotRepository(LoginUserSnapshotMapper snapshotMapper) {
        this.snapshotMapper = snapshotMapper;
    }

    /** 按 username 解析当前登录账号的 {@code user_id}/{@code dept_id}；查不到返回空。 */
    public Optional<LoginUserSnapshot> findLoginUserSnapshot(String username) {
        return Optional.ofNullable(snapshotMapper.findLoginUserSnapshot(username))
                .map(row -> new LoginUserSnapshot(row.getUserId(), row.getDeptId()));
    }

    /** 登录用户快照读模型。 */
    public record LoginUserSnapshot(Long userId, Long deptId) {
    }
}
