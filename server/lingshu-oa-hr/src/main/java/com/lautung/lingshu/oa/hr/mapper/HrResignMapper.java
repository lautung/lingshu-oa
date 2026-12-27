package com.lautung.lingshu.oa.hr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.hr.HrResign;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrResignQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrResignVo;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 离职单 Mapper（#376 骨架 + #379 读面，ADR 0071 §离职单）。
 *
 * <p>数据范围落在单据上的员工部门快照 {@code hr_resign.dept_id} 与员工账号快照
 * {@code hr_resign.user_id}；空集 {@code 1 = 0}。离职原因标签 join 启用的字典行
 * （{@code reasonCode} 原值照读，标签缺失时前端回退原值）。
 *
 * <p>原因字典校验是跨表小读（{@code sys_dict_data}，与 {@code AttendanceUserMapper} 同族例外）：
 * hr 不依赖 dict 模块，提交时只问「该类型下这个值是否存在且启用」。
 */
public interface HrResignMapper extends BaseMapper<HrResign> {

    List<HrResignVo> selectResignsByEmployee(@Param("employeeId") Long employeeId,
                                             @Param("query") HrResignQueryVo query,
                                             @Param("scope") DataScope scope);

    HrResignVo selectResignDetail(@Param("id") Long id, @Param("scope") DataScope scope);

    /** 行锁读存活离职单（提交事务首条查询，锁序：hr_resign → hr_employee，与 settle 一致）。 */
    HrResign selectByIdForUpdate(@Param("id") Long id);

    /** 启用中的离职原因字典项数（0 = 不存在或已停用）。 */
    @Select("select count(*) from sys_dict_data d where d.dict_type = 'hr_resign_reason' "
            + "and d.dict_value = #{reasonCode} and d.status = 1 and d.is_deleted = 0")
    int countEnabledReason(@Param("reasonCode") String reasonCode);

    /** 启用中的离职原因标签（调用前先确认 {@link #countEnabledReason} 大于 0）。 */
    @Select("select d.dict_label from sys_dict_data d where d.dict_type = 'hr_resign_reason' "
            + "and d.dict_value = #{reasonCode} and d.status = 1 and d.is_deleted = 0")
    String selectEnabledReasonLabel(@Param("reasonCode") String reasonCode);

    /**
     * 离职原因标签（不看启停）：终态回写把标签落进异动台账，之后字典项被停用也不该把历史
     * 记录退回成代码。读不到标签时调用方回退原值。
     */
    @Select("select d.dict_label from sys_dict_data d where d.dict_type = 'hr_resign_reason' "
            + "and d.dict_value = #{reasonCode} and d.is_deleted = 0")
    String selectReasonLabel(@Param("reasonCode") String reasonCode);
}
