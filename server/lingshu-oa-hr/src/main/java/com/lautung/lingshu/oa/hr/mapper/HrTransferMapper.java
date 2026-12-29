package com.lautung.lingshu.oa.hr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.hr.HrTransfer;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrTransferQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrTransferVo;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 调岗单 Mapper（#376 骨架 + #379 读面，ADR 0071 §调岗单）。
 *
 * <p>数据范围（ADR 0053/0057）落在单据上的<b>员工部门快照</b> {@code hr_transfer.dept_id}
 * （部门列）与员工账号快照 {@code hr_transfer.user_id}（本人列）；部门/本人集都空时是
 * {@code 1 = 0}，不是全表。详情与按员工读同档，不能靠 ID 绕过列表范围。手写 SQL 显式带
 * 存活过滤（ADR 0050）。
 */
public interface HrTransferMapper extends BaseMapper<HrTransfer> {

    List<HrTransferVo> selectTransfersByEmployee(@Param("employeeId") Long employeeId,
                                                 @Param("query") HrTransferQueryVo query,
                                                 @Param("scope") DataScope scope);

    HrTransferVo selectTransferDetail(@Param("id") Long id, @Param("scope") DataScope scope);

    /** 行锁读存活调岗单（提交事务首条查询，锁序：hr_transfer → hr_employee，与 settle 一致）。 */
    HrTransfer selectByIdForUpdate(@Param("id") Long id);
}
