package com.lautung.lingshu.oa.vo.process;

import com.lautung.lingshu.oa.vo.support.TimestampParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.sql.Timestamp;

@Data
@Schema(description = "Process")
public class ProcessQueryVo {

	@Schema(description = "关键字")
	private String keyword;

	@Schema(description = "用户id")
	private Long userId;

	private String createTimeBegin;
	private String createTimeEnd;

	@Schema(description = "状态（0：默认 1：审批中 2：审批通过 -1：拒绝）")
	private Integer status;

	/**
	 * 时间下界按 JDBC Timestamp 绑定（#639 T03）：MySQL/H2 隐式把字符串转 datetime，
	 * PostgreSQL 的 timestamp &gt;= varchar 无运算符；统一解析成 Timestamp 绑定，
	 * 三种库走时间参数且语义不变。
	 */
	public Timestamp getCreateTimeBeginTimestamp() {
		return TimestampParam.parse(createTimeBegin);
	}

	/** 时间上界 JDBC Timestamp 绑定（语义同 {@link #getCreateTimeBeginTimestamp()}）。 */
	public Timestamp getCreateTimeEndTimestamp() {
		return TimestampParam.parse(createTimeEnd);
	}
}
