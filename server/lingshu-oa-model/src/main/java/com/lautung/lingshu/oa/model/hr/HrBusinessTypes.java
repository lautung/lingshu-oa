package com.lautung.lingshu.oa.model.hr;

/**
 * 人事域的业务键（ADR 0067 值域）：调岗单与离职单各一个，供
 * {@code BusinessApprovalStarter/Callback/Reader} 使用，也是 {@code oa_business_template}
 * 映射与异动行 {@code business_type} 的字面量来源。
 */
public final class HrBusinessTypes {

    /** 调岗单（通过后回写档案部门/岗位并写调岗异动）。 */
    public static final String TRANSFER = "hr.transfer";

    /** 离职单（通过后档案置离职、写离职异动并停用账号）。 */
    public static final String RESIGN = "hr.resign";

    private HrBusinessTypes() {
    }
}
