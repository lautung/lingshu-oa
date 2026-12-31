package com.lautung.lingshu.oa.support;

import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * 共享的附件对象存储测试配置（#613 T11）：语义与原先各测试类内部
 * {@code AttachmentObjectStoreTestConfiguration} 相同；Redis 替身复用 {@link InMemoryRedisConfig}。
 */
@TestConfiguration
@Import(InMemoryRedisConfig.class)
public class AttachmentObjectStoreTestConfiguration {

    @Bean
    @Primary
    public TestAttachmentObjectStore testAttachmentObjectStore() {
        return new TestAttachmentObjectStore();
    }
}
