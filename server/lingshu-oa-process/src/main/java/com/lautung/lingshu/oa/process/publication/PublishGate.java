package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import com.lautung.lingshu.oa.process.ApprovalTemplateSupport;
import org.springframework.util.StringUtils;

import java.util.Objects;

/**
 * 发布与预约发布共用的前置门槛校验（#582/#604）：发布说明、版本草稿状态、修订一致性与
 * 模板用途都为唯一 owner，各写路径只按自己的锁序与差异文案调用同一判定。
 */
public final class PublishGate {

    public static final String RELEASE_NOTE_REQUIRED = "发布说明不能为空";
    public static final String RELEASE_NOTE_TOO_LONG = "发布说明过长";
    public static final String TEMPLATE_NOT_FOUND = "审批模板不存在";
    public static final String PUBLISH_ALREADY_PUBLISHED = "已发布的审批模板不能再发布";
    public static final String SCHEDULE_ALREADY_PUBLISHED = "已发布的审批模板不能预约发布";
    public static final String PURPOSE_REQUIRED = "请先确认模板用途，再发布";
    public static final String BUSINESS_TYPE_REQUIRED = "业务单据审批必须指定业务类型";
    private static final int RELEASE_NOTE_MAX_LENGTH = 500;

    private PublishGate() {
    }

    /** 去除首尾空白并校验发布说明必填与 500 字上限，返回落库用文本。 */
    public static String requireReleaseNote(String releaseNote) {
        String note = releaseNote == null ? null : releaseNote.trim();
        if (note == null || note.isEmpty()) {
            throw new BusinessException(201, RELEASE_NOTE_REQUIRED);
        }
        if (note.length() > RELEASE_NOTE_MAX_LENGTH) {
            throw new BusinessException(201, RELEASE_NOTE_TOO_LONG);
        }
        return note;
    }

    /** 校验模板仍是可写的未发布草稿；不存在或已发布按调用方文案拒绝。 */
    public static void requireDraftTemplate(ProcessTemplate template, String alreadyPublishedMessage) {
        if (template == null) {
            throw new BusinessException(201, TEMPLATE_NOT_FOUND);
        }
        requireWritableTemplate(template, alreadyPublishedMessage);
    }

    /** 校验模板仍处于未发布状态（调用方已自行确认模板存在）。 */
    public static void requireWritableTemplate(ProcessTemplate template, String alreadyPublishedMessage) {
        if (!ApprovalTemplateSupport.canWrite(template.getStatus())) {
            throw new BusinessException(201, alreadyPublishedMessage);
        }
    }

    /** 校验客户端修订号非空。 */
    public static void requireRevisionPresent(Integer expectedRevision) {
        if (expectedRevision == null) {
            throw new BusinessException(201, ApprovalTemplateSupport.修订缺失);
        }
    }

    /** 校验客户端修订号与模板当前修订一致，返回模板当前修订。 */
    public static int requireRevisionMatch(ProcessTemplate template, Integer expectedRevision) {
        int current = template == null || template.getRevision() == null ? 0 : template.getRevision();
        if (!Objects.equals(expectedRevision, current)) {
            throw new BusinessException(201, ApprovalTemplateSupport.修订冲突);
        }
        return current;
    }

    /** 校验修订非空且与模板当前修订一致，返回模板当前修订。 */
    public static int requireRevision(ProcessTemplate template, Integer expectedRevision) {
        requireRevisionPresent(expectedRevision);
        return requireRevisionMatch(template, expectedRevision);
    }

    /** 模板用途是否已确认（非待核实且定义存在）：发布门槛与发布检查共用同一判定。 */
    public static boolean purposeReady(ProcessTemplateDef def) {
        return def != null && !ApprovalTemplateSupport.isUnknownPurpose(def.getPurpose());
    }

    /** 业务单据用途是否已指定业务类型：发布门槛与发布检查共用同一判定。 */
    public static boolean businessTypeReady(ProcessTemplateDef def) {
        return def == null || !ApprovalTemplateSupport.isBusinessPurpose(def.getPurpose())
                || StringUtils.hasText(def.getBusinessType());
    }

    /** 发布前模板用途门槛：用途必须已确认，业务单据用途必须指定业务类型。 */
    public static void requirePublishPurpose(ProcessTemplateDef def) {
        if (!purposeReady(def)) {
            throw new BusinessException(201, PURPOSE_REQUIRED);
        }
        if (!businessTypeReady(def)) {
            throw new BusinessException(201, BUSINESS_TYPE_REQUIRED);
        }
    }
}
