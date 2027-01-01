package com.lautung.lingshu.oa.vo.system;

import com.lautung.lingshu.oa.vo.support.CreateTimeRangeQueryVo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * <p>
 * 用户查询实体
 * </p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class SysUserQueryVo extends CreateTimeRangeQueryVo {

	private String keyword;

	private Long roleId;
	private Long deptId;

	/** 列表与导出共用的状态筛选：1 正常 / 0 停用；空表示不过滤（#259）。 */
	private Integer status;
}
