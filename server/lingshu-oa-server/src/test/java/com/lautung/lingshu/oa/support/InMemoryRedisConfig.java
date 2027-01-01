package com.lautung.lingshu.oa.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;

/**
 * 共享的测试 Redis 替身配置（#613 T11）：等价上下文合并，避免每个测试类各定义一份内部类导致
 * Spring 无法复用上下文（每次启动约 1.3-2s）。语义与原先类内 {@code InMemoryRedisConfig} 相同。
 */
@TestConfiguration
public class InMemoryRedisConfig {

    @Bean
    @Primary
    public RedisTemplate<String, String> redisTemplate() {
        return new InMemoryRedisTemplate();
    }
}
