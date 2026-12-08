package com.lautung.lingshu.oa.kb.image;

/**
 * 知识库正文图片的对象存储端口（#394，ADR 0081）：默认实现是 {@link S3KbImageStore}
 * （复用现有私有附件桶的 {@code kb/images/} 前缀），合同测试可替换成内存实现。
 */
public interface KbImageStore {

    void put(String objectKey, byte[] content, String contentType);

    byte[] get(String objectKey);

    void delete(String objectKey);
}
