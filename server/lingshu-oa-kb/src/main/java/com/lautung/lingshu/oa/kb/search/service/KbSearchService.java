package com.lautung.lingshu.oa.kb.search.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.kb.search.repository.KbSearchRepository;
import com.lautung.lingshu.oa.kb.search.support.KbChineseTokenizer;
import com.lautung.lingshu.oa.kb.search.support.KbSearchSnippet;
import com.lautung.lingshu.oa.kb.service.impl.KbPermissionService;
import com.lautung.lingshu.oa.vo.kb.KbSearchCandidate;
import com.lautung.lingshu.oa.vo.kb.KbSearchHitVo;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 知识库全文检索（#640 T11 / #651，ADR 0112 / 编排 D16）：
 *
 * <ul>
 *   <li>默认查用户可读的正常空间已发布当前版本（含单篇分享），可选按空间过滤；</li>
 *   <li>草稿（{@code includeDrafts}）与归档空间（{@code includeArchived}）手动纳入，历史版本
 *       （{@code includeHistory}）独立开关；</li>
 *   <li>可读范围与计数都由 SQL 唯一谓词在过滤后计算，无权标题/片段/计数零泄露；</li>
 *   <li>部门协作者实时解析 {@code sys_user.dept_id}，不缓存可读用户集，调岗后即时隔离。</li>
 * </ul>
 */
@Service
public class KbSearchService {

    private static final int MAX_KEYWORD_LENGTH = 200;

    private final KbSearchRepository searchRepository;
    private final KbPermissionService permissionService;

    public KbSearchService(KbSearchRepository searchRepository,
                           KbPermissionService permissionService) {
        this.searchRepository = searchRepository;
        this.permissionService = permissionService;
    }

    public IPage<KbSearchHitVo> search(Long userId, String keyword, Long spaceId,
                                       boolean includeDrafts, boolean includeArchived,
                                       boolean includeHistory, Long page, Long limit) {
        Page<KbSearchHitVo> window = PageWindow.of(page, limit);
        String trimmed = keyword == null ? "" : keyword.trim();
        if (trimmed.isEmpty()) {
            return emptyPage(window);
        }
        if (trimmed.length() > MAX_KEYWORD_LENGTH) {
            throw new BusinessException(201, "检索关键字过长");
        }
        Long deptId = permissionService.resolveUserDeptId(userId);
        List<String> tokens = KbChineseTokenizer.queryTokens(trimmed);
        String queryText = String.join(" ", tokens);
        String likePattern = "%" + escapeLike(trimmed) + "%";

        long total = searchRepository.count(userId, deptId, spaceId, includeDrafts,
                includeArchived, includeHistory, queryText, likePattern);
        if (total == 0) {
            return emptyPage(window);
        }
        long offset = PageWindow.offset(window);
        List<KbSearchCandidate> rows = searchRepository.search(userId, deptId, spaceId,
                includeDrafts, includeArchived, includeHistory, queryText, likePattern,
                window.getSize(), offset);
        Page<KbSearchHitVo> result = new Page<>(window.getCurrent(), window.getSize(), total);
        result.setRecords(rows.stream().map(row -> toHit(row, trimmed)).toList());
        return result;
    }

    private KbSearchHitVo toHit(KbSearchCandidate row, String keyword) {
        KbSearchHitVo vo = new KbSearchHitVo();
        vo.setDocId(row.getDocId());
        vo.setSpaceId(row.getSpaceId());
        vo.setSpaceName(row.getSpaceName());
        vo.setVersionNo(row.getVersionNo());
        vo.setCurrentVersion(row.getCurrentVersion());
        vo.setTitle(row.getTitle());
        vo.setStatus(row.getStatus());
        boolean draft = row.getStatus() != null && row.getStatus() == 0;
        vo.setHistory(!draft && row.getVersionNo() != null && row.getCurrentVersion() != null
                && row.getVersionNo() < row.getCurrentVersion());
        vo.setChunkNo(row.getChunkNo());
        vo.setSnippet(KbSearchSnippet.excerpt(row.getChunkText(), keyword, draft));
        vo.setScore(row.getScore());
        vo.setPublishTime(row.getPublishTime());
        return vo;
    }

    private static <T> Page<T> emptyPage(Page<T> window) {
        Page<T> empty = new Page<>(window.getCurrent(), window.getSize(), 0);
        empty.setRecords(List.of());
        return empty;
    }

    private static String escapeLike(String value) {
        return value.replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }
}
