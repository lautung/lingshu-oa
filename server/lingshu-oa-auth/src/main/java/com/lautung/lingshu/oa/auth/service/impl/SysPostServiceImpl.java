package com.lautung.lingshu.oa.auth.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePorts;
import com.lautung.lingshu.oa.auth.repository.SysPostRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserPostRepository;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.vo.system.SysPostQueryVo;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 岗位服务（#248）；持久化经 Repository（#455，ADR 0086）。
 */
@Service
public class SysPostServiceImpl implements SysPostService {

    private final SysPostRepository postRepository;

    private final SysUserPostRepository userPostRepository;

    /** 人事档案引用端口（#376，ADR 0071）：hr 未装配时按无引用处理。 */
    private final ObjectProvider<EmployeeArchivePort> employeeArchivePort;

    public SysPostServiceImpl(SysPostRepository postRepository,
                              SysUserPostRepository userPostRepository,
                              ObjectProvider<EmployeeArchivePort> employeeArchivePort) {
        this.postRepository = postRepository;
        this.userPostRepository = userPostRepository;
        this.employeeArchivePort = employeeArchivePort;
    }

    @Override
    public void updatePost(SysPost post) {
        if (post.getId() == null || getById(post.getId()) == null) {
            throw new BusinessException(201, "岗位不存在");
        }
        if (!postRepository.updateById(post)) {
            throw new BusinessException(201, "岗位不存在");
        }
    }

    @Override
    @Transactional
    public void removePost(Long id) {
        // 首条语句锁定岗位行，确保占用检查与逻辑删除处于同一事务且并发删除/占用判定串行（#481）。
        if (id == null || postRepository.findByIdForUpdate(id).isEmpty()) {
            throw new BusinessException(201, "岗位不存在");
        }
        // 只统计未删除用户：存活谓词收敛在 mapper 方法里，service 不再拼 SQL（#248）。
        if (userPostRepository.countLiveUsersByPostId(id) > 0) {
            throw new BusinessException(201, "岗位已分配用户，不能删除");
        }
        // 档案引用也算删除保护（#376，ADR 0071）：档案的主岗位是单值列，无账号档案也会引用。
        if (EmployeeArchivePorts.resolve(employeeArchivePort).isPostReferenced(id)) {
            throw new BusinessException(201, "该岗位存在人事档案，不能删除");
        }
        if (!postRepository.removeById(id)) {
            throw new BusinessException(201, "岗位不存在");
        }
    }

    @Override
    public List<Long> validateAssignablePostIds(List<Long> postIds) {
        List<Long> normalized = postIds == null ? List.of() : postIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new))
                .stream()
                .toList();
        if (normalized.isEmpty()) {
            return List.of();
        }
        List<SysPost> posts = postRepository.findByIds(normalized);
        if (posts.size() != normalized.size()) {
            throw new BusinessException(201, "岗位不存在");
        }
        if (posts.stream().anyMatch(post -> post.getStatus() == null || post.getStatus() != 1)) {
            throw new BusinessException(201, "岗位已停用");
        }
        return normalized;
    }

    @Override
    public List<SysPost> findEnabledOptions() {
        return postRepository.findEnabledOrderedBySort();
    }

    @Override
    public SysPost getById(Serializable id) {
        return postRepository.getById(id);
    }

    @Override
    public List<SysPost> list() {
        return postRepository.list();
    }

    @Override
    public List<SysPost> listByIds(Collection<? extends Serializable> ids) {
        return postRepository.findByIds(ids);
    }

    @Override
    public boolean save(SysPost post) {
        return postRepository.save(post);
    }

    @Override
    public IPage<SysPost> findPostPage(Page<SysPost> page, SysPostQueryVo query) {
        return postRepository.pageByQuery(page, query);
    }
}
