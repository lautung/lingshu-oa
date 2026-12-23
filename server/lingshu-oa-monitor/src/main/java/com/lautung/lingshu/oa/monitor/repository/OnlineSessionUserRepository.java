package com.lautung.lingshu.oa.monitor.repository;

import com.lautung.lingshu.oa.monitor.mapper.OnlineSessionUser;
import com.lautung.lingshu.oa.monitor.mapper.OnlineSessionUserMapper;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * 在线用户快照只读入口（#449，ADR 0086）：{@link OnlineSessionUserMapper} 不继承
 * {@code BaseMapper}，用普通 {@code @Repository} 包装（不继承 {@code CrudRepository}），
 * 只暴露语义方法。
 */
@Repository
public class OnlineSessionUserRepository {

    private final OnlineSessionUserMapper onlineSessionUserMapper;

    public OnlineSessionUserRepository(OnlineSessionUserMapper onlineSessionUserMapper) {
        this.onlineSessionUserMapper = onlineSessionUserMapper;
    }

    /** 按用户 id 批量取会话判定所需的用户快照（显式含 is_deleted，绕过 @TableLogic）。 */
    public List<OnlineSessionUser> findByIds(Collection<Long> ids) {
        return onlineSessionUserMapper.findByIds(ids);
    }
}
