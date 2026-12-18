package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.repository.SysUserPostRepository;
import com.lautung.lingshu.oa.auth.service.SysUserPostService;
import com.lautung.lingshu.oa.model.system.SysUserPost;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

@Service
public class SysUserPostServiceImpl implements SysUserPostService {

    private final SysUserPostRepository userPostRepository;

    public SysUserPostServiceImpl(SysUserPostRepository userPostRepository) {
        this.userPostRepository = userPostRepository;
    }

    @Override
    @Transactional
    public void replaceUserPosts(Long userId, List<Long> postIds) {
        userPostRepository.deleteByUserId(userId);
        for (Long postId : postIds) {
            SysUserPost relation = new SysUserPost();
            relation.setUserId(userId);
            relation.setPostId(postId);
            userPostRepository.save(relation);
        }
    }

    @Override
    public List<Long> findUserPostIds(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return userPostRepository.findByUserIdOrderedById(userId)
                .stream()
                .map(SysUserPost::getPostId)
                .filter(Objects::nonNull)
                .toList();
    }

    @Override
    public List<SysUserPost> findByUserIds(Collection<Long> userIds) {
        return userPostRepository.findByUserIdsOrderedById(userIds);
    }
}
