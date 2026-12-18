package com.lautung.lingshu.oa.notice.repository;

import com.lautung.lingshu.oa.notice.mapper.NoticeUserMapper;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.Optional;

/**
 * 发布人姓名快照只读入口（#446，ADR 0086）：{@link NoticeUserMapper} 不继承 {@code BaseMapper}，
 * 用普通 {@code @Repository} 包装（不继承 {@code CrudRepository}），只暴露语义方法。
 */
@Repository
public class NoticeUserRepository {

    private final NoticeUserMapper noticeUserMapper;

    public NoticeUserRepository(NoticeUserMapper noticeUserMapper) {
        this.noticeUserMapper = noticeUserMapper;
    }

    /** 按用户 id 读取 {@code sys_user.name}；不存在或为空返回空。 */
    public Optional<String> findUserName(Long userId) {
        return Optional.ofNullable(noticeUserMapper.selectUserName(userId))
                .filter(StringUtils::hasText);
    }
}
