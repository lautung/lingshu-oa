package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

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
		return parseTimestamp(createTimeBegin);
	}

	/** 时间上界 JDBC Timestamp 绑定（语义同 {@link #getCreateTimeBeginTimestamp()}）。 */
	public Timestamp getCreateTimeEndTimestamp() {
		return parseTimestamp(createTimeEnd);
	}

	private static Timestamp parseTimestamp(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String value = raw.trim();
		try {
			if (value.length() == 10) {
				return Timestamp.valueOf(LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE)
						.atStartOfDay());
			}
			return Timestamp.valueOf(LocalDateTime.parse(
					value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
		} catch (DateTimeParseException invalid) {
			throw new IllegalArgumentException("时间格式无效：" + raw, invalid);
		}
	}
}