package com.lautung.lingshu.oa.auth.service;

import com.lautung.lingshu.oa.model.system.SysUserPost;

import java.util.Collection;
import java.util.List;

/**
 * 用户岗位关联服务（#248）：写路径只做整体替换；用户页编辑回读见 {@link #findUserPostIds}（#249）。
 */
public interface SysUserPostService {

    /** 用提交集合替换该用户的岗位关联；空列表即清空，调用方负责区分「未传」。 */
    void replaceUserPosts(Long userId, List<Long> postIds);

    /** 该用户当前挂载的岗位 id（按关联行顺序）；无关联返回空列表。 */
    List<Long> findUserPostIds(Long userId);

    /** 一批用户的岗位关联行（按关联行 id 升序；导出批量投影）。 */
    List<SysUserPost> findByUserIds(Collection<Long> userIds);
}
