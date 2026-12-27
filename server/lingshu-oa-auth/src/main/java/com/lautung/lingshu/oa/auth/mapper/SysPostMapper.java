package com.lautung.lingshu.oa.auth.mapper;

import com.lautung.lingshu.oa.model.system.SysPost;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 岗位 Mapper（#248）。表结构由 V110 建立；本票只做 CRUD 与用户侧分配。
 */
public interface SysPostMapper extends BaseMapper<SysPost> {

    /** 行锁读存活岗位，确保删除保护检查与逻辑删在同一事务内串行执行（#481）。 */
    @Select("SELECT * FROM sys_post WHERE id = #{id} AND is_deleted = 0 FOR UPDATE")
    SysPost selectByIdForUpdate(@Param("id") Long id);
}
