package com.lautung.lingshu.oa.kb.search.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.kb.KbChunk;

/**
 * 知识文档检索分块 Mapper（#651，ADR 0112）：只走 BaseMapper，条件读写收在 Repository。
 */
public interface KbChunkMapper extends BaseMapper<KbChunk> {
}
