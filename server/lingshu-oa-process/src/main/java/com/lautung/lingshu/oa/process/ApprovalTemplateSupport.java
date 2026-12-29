package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.model.process.OaBusinessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 审批模板未发布 / 已发布与模板用途/流程来源：能力判断与口径常量只在这里认状态数字。
 */
public final class ApprovalTemplateSupport {

    public static final int 未发布 = 0;
    public static final int 已发布 = 1;

    /** 模板用途：通用审批（审批中心发起）。 */
    public static final String 用途_通用 = "GENERAL";
    /** 模板用途：指定业务单据审批。 */
    public static final String 用途_业务 = "BUSINESS";
    /** 模板用途：历史数据或关系无法确认，需核实，禁止默认开放通用发起。 */
    public static final String 用途_待核实 = "UNKNOWN";

    /** 流程来源：上传流程 zip（历史模板均为此来源）。 */
    public static final String 来源_上传 = "UPLOAD";
    /** 流程来源：可视化设计。 */
    public static final String 来源_可视化 = "VISUAL";

    /** 保存或发布所带修订与库内当前修订不一致时的统一冲突文案（ADR 0095）。 */
    public static final String 修订冲突 = "审批模板已被其他管理员更新，请查看最新版后重试";
    /** 保存或发布缺少客户端读取的修订。 */
    public static final String 修订缺失 = "审批模板修订不能为空";

    private ApprovalTemplateSupport() {
    }

    public static boolean canInitiate(Integer status) {
        return status != null && status == 已发布;
    }

    public static boolean canWrite(Integer status) {
        return !canInitiate(status);
    }

    public static boolean isKnownProcessSource(String source) {
        return 来源_上传.equals(source) || 来源_可视化.equals(source);
    }

    public static boolean isGenericPurpose(String purpose) {
        return 用途_通用.equals(purpose);
    }

    public static boolean isBusinessPurpose(String purpose) {
        return 用途_业务.equals(purpose);
    }

    public static boolean isUnknownPurpose(String purpose) {
        return purpose == null || 用途_待核实.equals(purpose);
    }

    /** 模板是否启用（缺省视为启用，兼容旧行）。 */
    public static boolean isEnabled(Integer enabled) {
        return enabled == null || enabled != 0;
    }

    /** 可视化版本的流程定义 key（按版本行 id + 版本号确定，发布与产物导出共用）。 */
    public static String visualProcessDefinitionKey(Long versionId, Integer versionNo) {
        int no = versionNo == null ? 1 : versionNo;
        return "visual_" + versionId + "_v" + no;
    }

    /**
     * 解析版本用于条件字段目录/模拟指纹/产物生成的业务类型（唯一 owner，review #587）：
     * 模板用途为业务且已填业务类型优先；缺失时回落业务绑定映射（模板层 id，兼容旧数据按版本 id）。
     */
    public static String resolveBusinessType(
            ProcessTemplate version, ProcessTemplateDef def, List<OaBusinessTemplate> bindings) {
        if (def != null && isBusinessPurpose(def.getPurpose())
                && StringUtils.hasText(def.getBusinessType())) {
            return def.getBusinessType();
        }
        if (version == null) {
            return null;
        }
        Long templateId = version.getTemplateId() != null ? version.getTemplateId() : version.getId();
        if (templateId == null) {
            return null;
        }
        List<OaBusinessTemplate> rows = bindings == null ? List.of() : bindings;
        return rows.stream()
                .filter(mapping -> mapping != null && StringUtils.hasText(mapping.getBusinessType()))
                .filter(mapping -> templateId.equals(mapping.getProcessTemplateId())
                        || (version.getId() != null
                        && version.getId().equals(mapping.getProcessTemplateId())))
                .map(OaBusinessTemplate::getBusinessType)
                .filter(StringUtils::hasText)
                .findFirst()
                .orElse(null);
    }
}
