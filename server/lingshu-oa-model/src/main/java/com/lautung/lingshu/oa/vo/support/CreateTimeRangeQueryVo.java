package com.lautung.lingshu.oa.vo.support;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * 列表/导出查询共用的创建时间范围入参（#639 review）：API 字段名保持
 * {@code createTimeBegin} / {@code createTimeEnd} 字符串形状，MyBatis 参数与仓储绑定使用
 * 继承而来的 {@code getCreateTimeBeginTimestamp()} / {@code getCreateTimeEndTimestamp()}，
 * 把 JDBC {@link Timestamp} 解析收敛到一处，避免四个 QueryVo 重复维护。
 */
public abstract class CreateTimeRangeQueryVo implements Serializable {

    private static final long serialVersionUID = 1L;

    private String createTimeBegin;

    private String createTimeEnd;

    public String getCreateTimeBegin() {
        return createTimeBegin;
    }

    public void setCreateTimeBegin(String createTimeBegin) {
        this.createTimeBegin = createTimeBegin;
    }

    public String getCreateTimeEnd() {
        return createTimeEnd;
    }

    public void setCreateTimeEnd(String createTimeEnd) {
        this.createTimeEnd = createTimeEnd;
    }

    /** 时间下界按 JDBC Timestamp 绑定：PostgreSQL 的 timestamp 与 varchar 无比较运算符。 */
    public Timestamp getCreateTimeBeginTimestamp() {
        return TimestampParam.parse(createTimeBegin);
    }

    /** 时间上界 JDBC Timestamp 绑定（语义同 {@link #getCreateTimeBeginTimestamp()}）。 */
    public Timestamp getCreateTimeEndTimestamp() {
        return TimestampParam.parse(createTimeEnd);
    }

    /** 入口校验：非法时间格式抛出带命名文案的 {@link IllegalArgumentException}。 */
    public void validateTimeRange() {
        getCreateTimeBeginTimestamp();
        getCreateTimeEndTimestamp();
    }
}
