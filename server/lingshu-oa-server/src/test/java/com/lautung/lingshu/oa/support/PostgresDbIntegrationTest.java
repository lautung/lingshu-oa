package com.lautung.lingshu.oa.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * db:integration 测试类的统一装配（#639 T02）：真实 PostgreSQL（{@code pg} profile + Testcontainers
 * 动态数据源）上的真实 HTTP 合同测试，沿用 test profile 的内存 Redis 与会话测试配置。
 *
 * <p>命名约定：测试类名为 {@code Postgres*DbIntegration}（不以 Test 结尾，常规 {@code mvn test}
 * 仍只跑 H2 合同测试），每个类必须用自己的 {@code @DynamicPropertySource} 调用
 * {@link PostgresDbIntegrationSupport#registerDatabase} 建独立空库。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "pg"})
@Import(InMemoryRedisConfig.class)
public @interface PostgresDbIntegrationTest {
}
