package com.lautung.lingshu.oa.model.kb;

/**
 * 知识库域在 {@code oa_attachment} 中使用的业务类型常量（#394，ADR 0081 / ADR 0072）。
 */
public final class KbBusinessTypes {

    /** 知识文档文末独立附件，业务主键为 {@code kb_doc.id}。 */
    public static final String KB_DOC = "kb.doc";

    private KbBusinessTypes() {
    }
}
