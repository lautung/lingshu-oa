package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;

import java.util.Objects;

/**
 * 审批模板发起资格的唯一判定（#567，ADR 0093；CODING_STANDARDS「同一判定只有一个 owner」）。
 * 通用发起（列表、详情、旧链接、直接提交）与业务发起（业务单据提交）共用这一处：
 * 用途、启停、当前生效版本、发布证据与业务绑定都在这里回答「能不能发起、为什么不能」。
 */
public final class TemplateInitiationPolicy {

    public static final String 未发布 = "未发布的审批模板不能发起";
    public static final String 证据不可用 = "暂不可发起，需核实原审批内容";
    public static final String 用途待核实 = "暂不可发起，需核实模板用途或关系";
    public static final String 已停用 = "审批模板已停用，暂不可发起";
    public static final String 通用入口拒绝业务模板 = "业务单据请从业务页发起";
    public static final String 非当前生效版本 = "审批模板已更新，请核对新版后重新提交";
    public static final String 业务模板用途不符 = "业务模板用途不符，不能发起";
    public static final String 业务模板与业务类型不符 = "业务模板与业务类型不匹配，不能发起";

    /** 发起入口：通用审批中心或指定业务单据。 */
    public enum Channel {
        GENERIC,
        BUSINESS
    }

    public record Verdict(boolean allowed, String message) {

        public static Verdict allow() {
            return new Verdict(true, null);
        }

        public static Verdict deny(String message) {
            return new Verdict(false, message);
        }
    }

    private TemplateInitiationPolicy() {
    }

    /**
     * 判定一份已发布版本能否在给定入口发起。
     *
     * @param version         版本行（发起或展示所针对的版本）
     * @param def             模板层；缺失视为待核实用途
     * @param evidenceUsable  发布记录完整且发布证据/引擎绑定可用
     * @param boundToBusiness 模板是否被业务映射（仅通用入口关心）
     * @param channel         发起入口
     * @param businessType    业务发起时的业务类型（通用入口忽略）
     */
    public static Verdict evaluate(
            ProcessTemplate version,
            ProcessTemplateDef def,
            boolean evidenceUsable,
            boolean boundToBusiness,
            Channel channel,
            String businessType) {
        return evaluateCore(version, def, evidenceUsable, boundToBusiness, channel, businessType, true);
    }

    /**
     * 重新启用时的资格判定（ADR 0093「启用也须核验发起资格和发布证据」）：
     * 除「当前是否启用」本身之外，其余门槛与发起判定完全一致——证据、用途、当前版本、
     * 入口与业务绑定都必须成立，启用不得绕过任何一条。
     */
    public static Verdict evaluateForActivation(
            ProcessTemplate version,
            ProcessTemplateDef def,
            boolean evidenceUsable,
            boolean boundToBusiness,
            Channel channel,
            String businessType) {
        return evaluateCore(version, def, evidenceUsable, boundToBusiness, channel, businessType, false);
    }

    private static Verdict evaluateCore(
            ProcessTemplate version,
            ProcessTemplateDef def,
            boolean evidenceUsable,
            boolean boundToBusiness,
            Channel channel,
            String businessType,
            boolean requireEnabled) {
        if (version == null || !ApprovalTemplateSupport.canInitiate(version.getStatus())) {
            return Verdict.deny(未发布);
        }
        if (!evidenceUsable) {
            return Verdict.deny(证据不可用);
        }
        if (def == null || ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose())) {
            return Verdict.deny(用途待核实);
        }
        if (requireEnabled && !ApprovalTemplateSupport.isEnabled(def.getEnabled())) {
            return Verdict.deny(已停用);
        }
        if (channel == Channel.GENERIC) {
            if (!ApprovalTemplateSupport.isGenericPurpose(def.getPurpose()) || boundToBusiness) {
                return Verdict.deny(通用入口拒绝业务模板);
            }
            if (!Objects.equals(def.getCurrentVersionId(), version.getId())) {
                return Verdict.deny(非当前生效版本);
            }
            return Verdict.allow();
        }
        if (!ApprovalTemplateSupport.isBusinessPurpose(def.getPurpose())) {
            return Verdict.deny(业务模板用途不符);
        }
        if (businessType == null || businessType.isBlank()
                || !Objects.equals(def.getBusinessType(), businessType)) {
            return Verdict.deny(业务模板与业务类型不符);
        }
        if (!Objects.equals(def.getCurrentVersionId(), version.getId())) {
            return Verdict.deny(非当前生效版本);
        }
        return Verdict.allow();
    }
}
