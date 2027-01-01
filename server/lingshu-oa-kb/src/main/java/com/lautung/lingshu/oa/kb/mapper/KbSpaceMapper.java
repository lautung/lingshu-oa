package com.lautung.lingshu.oa.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 知识空间 Mapper（#393）。
 */
@Mapper
public interface KbSpaceMapper extends BaseMapper<KbSpace> {

    /**
     * 锁住空间行（#398，CODING_STANDARDS 并发节「获锁前无非锁读」）：目录树移动、删非空目录、
     * 增删空间成员这类「先读整个空间的状态再写」的操作，必须在事务内把本查询放在第一条 DB 语句，
     * 把同一空间的结构写串行化。
     *
     * <p>先普通读再 {@code FOR UPDATE} 会让 InnoDB {@code REPEATABLE READ} 提前定格读视图：
     * 锁后仍按旧快照判「目录是否为空」「是否还有另一名管理员」，两个并发删除/降级会同时通过。
     */
    KbSpace selectByIdForUpdate(@Param("id") Long id);

    Long lockByDocId(@Param("docId") Long docId);
}
