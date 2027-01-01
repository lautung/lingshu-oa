package com.lautung.lingshu.oa.kb.version.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.kb.KbDocVersion;

/**
 * 知识文档版本快照 Mapper（#648，ADR 0110）：只走 BaseMapper，查询在 Repository 用 Wrapper 收口。
 */
public interface KbDocVersionMapper extends BaseMapper<KbDocVersion> {
}
