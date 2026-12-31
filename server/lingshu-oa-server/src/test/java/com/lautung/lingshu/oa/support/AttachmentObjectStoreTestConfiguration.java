package com.lautung.lingshu.oa.support;

import com.lautung.lingshu.oa.process.attachment.TestAttachmentObjectStore;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;

/**
 * 共享的附件对象存储 + Redis 测试配置（#613 T11）：语义与原先各测试类内部
 * {@code AttachmentObjectStoreTestConfiguration} 相同。
 */
@TestConfiguration
public class AttachmentObjectStoreTestConfiguration {

    @Bean
    @Primary
    public TestAttachmentObjectStore testAttachmentObjectStore() {
        return new TestAttachmentObjectStore();
    }

    @Bean
    @Primary
    public RedisTemplate<String, String> redisTemplate() {
        return new InMemoryRedisTemplate();
    }
}
