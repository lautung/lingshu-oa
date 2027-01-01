package com.lautung.lingshu.oa.vo.process;

import com.lautung.lingshu.oa.vo.support.CreateTimeRangeQueryVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "Process")
public class ProcessQueryVo extends CreateTimeRangeQueryVo {

	@Schema(description = "关键字")
	private String keyword;

	@Schema(description = "用户id")
	private Long userId;

	@Schema(description = "状态（0：默认 1：审批中 2：审批通过 -1：拒绝）")
	private Integer status;
}
