package com.lautung.lingshu.oa.kb.image;

import com.lautung.lingshu.oa.storage.StorageS3Properties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * 知识库正文图片的 S3 实现（#394，ADR 0081）：复用 {@code lingshu-oa-storage} 装配的私有附件桶，
 * 对象键由 kb 模块自己生成（{@code kb/images/<uuid>}），不新增桶、不改桶策略。
 */
@Component
public class S3KbImageStore implements KbImageStore {

    private final S3Client s3Client;
    private final StorageS3Properties properties;

    public S3KbImageStore(S3Client attachmentS3Client, StorageS3Properties properties) {
        this.s3Client = attachmentS3Client;
        this.properties = properties;
    }

    @Override
    public void put(String objectKey, byte[] content, String contentType) {
        s3Client.putObject(PutObjectRequest.builder()
                        .bucket(properties.getBucket())
                        .key(objectKey)
                        .contentType(contentType)
                        .build(),
                RequestBody.fromBytes(content));
    }

    @Override
    public byte[] get(String objectKey) {
        return s3Client.getObjectAsBytes(GetObjectRequest.builder()
                        .bucket(properties.getBucket())
                        .key(objectKey)
                        .build())
                .asByteArray();
    }

    @Override
    public void delete(String objectKey) {
        s3Client.deleteObject(DeleteObjectRequest.builder()
                .bucket(properties.getBucket())
                .key(objectKey)
                .build());
    }
}
