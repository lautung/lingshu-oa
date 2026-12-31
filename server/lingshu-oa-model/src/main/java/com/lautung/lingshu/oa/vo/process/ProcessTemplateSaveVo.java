package com.lautung.lingshu.oa.vo.process;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 审批模板保存响应（#607，ADR 0099）：返回模板 id 与保存后的修订，供可视化编辑
 * 停留在编辑页继续自动保存（新建首次保存后取得 id，更新后取得递增修订）。
 */
@Data
@Schema(description = "审批模板保存结果")
public class ProcessTemplateSaveVo {

    @Schema(description = "审批模板 id")
    private Long id;

    @Schema(description = "保存后的修订（新建为 0，更新成功递增 1）")
    private Integer revision;

    public static ProcessTemplateSaveVo of(Long id, Integer revision) {
        ProcessTemplateSaveVo vo = new ProcessTemplateSaveVo();
        vo.setId(id);
        vo.setRevision(revision == null ? 0 : revision);
        return vo;
    }
}
