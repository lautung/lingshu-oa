package com.lautung.lingshu.oa.auth.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.vo.system.SysPostQueryVo;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;

/**
 * 岗位服务（#248）：CRUD、删除保护与用户写路径的岗位校验。
 * 岗位只是职务标签，不产生授权、不参与审批分配、不套数据范围。
 */
public interface SysPostService {

    /**
     * 更新岗位；行不存在是明确拒绝（200 + 201），不是静默无操作（ADR 0034 的空字段语义）。
     */
    void updatePost(SysPost post);

    /** 删除岗位；仍有未删除用户挂载时拒绝，不级联清关联行。 */
    void removePost(Long id);

    /**
     * 校验并规范化用户提交的岗位集合：去重、去 null，要求每个 id 都存在且未停用。
     * 空列表合法（表示不挂岗位 / 清空）；null 由调用方按「未传」处理。
     */
    List<Long> validateAssignablePostIds(List<Long> postIds);

    /**
     * 用户页岗位多选的只读选项（#249）：只返回启用且未删除的岗位，按 sortValue、id 升序。
     * 复用用户页的页面授予，不要求 {@code /system/sysPost} 页面授予。
     */
    List<SysPost> findEnabledOptions();

    /** 按 id 读岗位（跨模块 hr 与 auth 内部使用的显式方法，#455 收口）。 */
    SysPost getById(Serializable id);

    /** 全量未删除岗位（导入按名称匹配）。 */
    List<SysPost> list();

    /** 按 id 批量读未删除岗位（导出批量岗位名）。 */
    List<SysPost> listByIds(Collection<? extends Serializable> ids);

    /** 新增岗位（管理页只创建，不带主键）。 */
    boolean save(SysPost post);

    /** 岗位管理分页：编码/名称模糊、状态过滤，按 sortValue、id 升序。 */
    IPage<SysPost> findPostPage(Page<SysPost> page, SysPostQueryVo query);
}
