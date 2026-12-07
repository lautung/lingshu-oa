package com.lautung.lingshu.oa.vo.hr;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 可绑定账号选项（#377，ADR 0071）：只列启用账号，排除已被其他未删除档案占用的账号；
 * 编辑时传 {@code employeeId} 把自己当前的绑定留在候选里。
 */
@Data
@Schema(description = "员工可绑定账号选项")
public class HrEmployeeAccountVo {

    @Schema(description = "账号 id")
    private Long id;

    @Schema(description = "用户名")
    private String username;

    @Schema(description = "姓名")
    private String name;

    /** 下拉展示文案：有姓名时「姓名（用户名）」，否则用户名。 */
    public String getLabel() {
        return name == null || name.isBlank() ? username : name + "（" + username + "）";
    }
}
