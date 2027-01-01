package com.lautung.lingshu.oa.vo.system;

import com.lautung.lingshu.oa.vo.support.TimestampParam;
import lombok.Data;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * 操作日志列表的过滤条件（ADR 0054，#214）。
 *
 * <p>时间范围入参保持 API 字符串形状，查询绑定统一转 JDBC {@link Timestamp}（#639/#647）：
 * PostgreSQL 的 timestamp 与 varchar 无比较运算符；数据范围不在这里，由
 * {@code DataScopeProvider} 按当前登录人解析后作为查询参数传入。
 */
@Data
public class SysOperLogQueryVo implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 操作人 id，精确匹配 {@code oper_id}（#214 的补充过滤，便于按人排障）。 */
    private Long operId;

    /** 操作人姓名，模糊匹配 {@code oper_name}。 */
    private String operName;

    /** 操作名称，模糊匹配 {@code title}。 */
    private String title;

    /** {@code BusinessType.getCode()}。 */
    private Integer businessType;

    /** 0 成功 / 1 失败。 */
    private Integer status;

    private String createTimeBegin;

    private String createTimeEnd;

    public Timestamp getCreateTimeBeginTimestamp() {
        return TimestampParam.parse(createTimeBegin);
    }

    public Timestamp getCreateTimeEndTimestamp() {
        return TimestampParam.parse(createTimeEnd);
    }
}
