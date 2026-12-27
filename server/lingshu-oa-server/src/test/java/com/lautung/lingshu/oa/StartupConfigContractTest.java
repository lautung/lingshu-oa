package com.lautung.lingshu.oa;

import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.webmvc.api.OpenApiWebMvcResource;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springdoc.webmvc.ui.SwaggerConfig;
import org.springdoc.webmvc.ui.SwaggerWelcomeWebMvc;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettucePoolingClientConfiguration;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 启动配置默认值契约（#484）：
 * 1) dev 的 Redis 配置使用 {@code spring.data.redis.*} 与 {@code lettuce.pool.*}，并实际装配到
 *    {@link LettuceConnectionFactory}；
 * 2) 独立启动的默认 profile 不指向 {@code dev}，OpenAPI / Swagger UI Bean 按 profile 开关控制。
 */
class StartupConfigContractTest {

    private final ApplicationContextRunner redisContextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration.class));

    private final WebApplicationContextRunner openApiContextRunner = new WebApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(
                    WebMvcAutoConfiguration.class,
                    SpringDocConfiguration.class,
                    SpringDocConfigProperties.class,
                    SpringDocWebMvcConfiguration.class,
                    SwaggerConfig.class,
                    SwaggerUiConfigProperties.class,
                    SwaggerUiOAuthProperties.class));

    @Test
    void devProfileBindsSpringDataRedisAndEnablesLettucePool() {
        redisContextRunner
                .withPropertyValues("spring.profiles.active=dev")
                .run(context -> {
                    DataRedisProperties props = context.getBean(DataRedisProperties.class);
                    assertEquals("localhost", props.getHost());
                    assertEquals(6379, props.getPort());
                    assertEquals(0, props.getDatabase());
                    assertEquals("", props.getPassword());
                    assertEquals(Duration.ofMillis(1800000), props.getTimeout());
                    assertEquals(20, props.getLettuce().getPool().getMaxActive());
                    assertEquals(Duration.ofMillis(-1), props.getLettuce().getPool().getMaxWait());
                    assertEquals(5, props.getLettuce().getPool().getMaxIdle());
                    assertEquals(0, props.getLettuce().getPool().getMinIdle());

                    LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
                    assertEquals("localhost", factory.getHostName());
                    assertEquals(6379, factory.getPort());
                    assertEquals(0, factory.getDatabase());
                    assertNull(factory.getPassword());
                    assertFalse(factory.getStandaloneConfiguration().getPassword().isPresent());
                    assertEquals(Duration.ofMillis(1800000),
                            factory.getClientConfiguration().getCommandTimeout());
                    LettucePoolingClientConfiguration pooling = assertInstanceOf(
                            LettucePoolingClientConfiguration.class,
                            factory.getClientConfiguration(),
                            "dev 连接池配置须通过 LettucePoolingClientConfiguration 实际生效");
                    GenericObjectPoolConfig<?> poolConfig = pooling.getPoolConfig();
                    assertEquals(20, poolConfig.getMaxTotal());
                    assertEquals(Duration.ofMillis(-1), poolConfig.getMaxWaitDuration());
                    assertEquals(5, poolConfig.getMaxIdle());
                    assertEquals(0, poolConfig.getMinIdle());
                });
    }

    @Test
    void devProfileRedisOverridesTakeEffectOnConnectionFactory() {
        redisContextRunner
                .withPropertyValues(
                        "spring.profiles.active=dev",
                        "spring.data.redis.host=127.0.0.2",
                        "spring.data.redis.port=16379",
                        "spring.data.redis.database=3",
                        "spring.data.redis.password=dev-secret")
                .run(context -> {
                    LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
                    assertEquals("127.0.0.2", factory.getHostName());
                    assertEquals(16379, factory.getPort());
                    assertEquals(3, factory.getDatabase());
                    assertEquals("dev-secret", factory.getPassword());
                    assertInstanceOf(LettucePoolingClientConfiguration.class,
                            factory.getClientConfiguration());
                });
    }

    @Test
    void noApplicationYamlDeclaresDeprecatedSpringRedisOrJedisPrefix() {
        for (String resource : new String[]{
                "application.yml",
                "application-dev.yml",
                "application-demo.yml",
                "application-prod.yml",
                "application-test.yml"}) {
            Map<String, Object> root = loadYaml(resource);
            Object springObj = root.get("spring");
            if (springObj instanceof Map<?, ?> spring) {
                assertFalse(spring.containsKey("redis"),
                        resource + " 不应再声明已废弃的 spring.redis.* 前缀");
                Object dataObj = spring.get("data");
                if (dataObj instanceof Map<?, ?> data) {
                    Object redisObj = data.get("redis");
                    if (redisObj instanceof Map<?, ?> redis) {
                        assertFalse(redis.containsKey("jedis"),
                                resource + " 应使用 spring.data.redis.lettuce 而非 jedis");
                    }
                }
            }
        }
    }

    @Test
    void openApiBeansAreRegisteredOnlyForDevProfile() {
        openApiContextRunner.run(context -> {
            assertFalse(context.containsBeanDefinition("openApiResource")
                            || context.getBeanNamesForType(OpenApiWebMvcResource.class).length > 0,
                    "默认独立启动不应注册 OpenApiWebMvcResource");
            assertEquals(0, context.getBeanNamesForType(SwaggerWelcomeWebMvc.class).length,
                    "默认独立启动不应注册 SwaggerWelcomeWebMvc");
        });

        openApiContextRunner
                .withPropertyValues("spring.profiles.active=dev")
                .run(context -> {
                    assertEquals(1, context.getBeanNamesForType(OpenApiWebMvcResource.class).length,
                            "dev profile 应注册 OpenApiWebMvcResource");
                    assertEquals(1, context.getBeanNamesForType(SwaggerWelcomeWebMvc.class).length,
                            "dev profile 应注册 SwaggerWelcomeWebMvc");
                });

        openApiContextRunner
                .withPropertyValues("spring.profiles.active=dev,demo")
                .run(context -> {
                    assertEquals(0, context.getBeanNamesForType(OpenApiWebMvcResource.class).length,
                            "dev,demo 演示栈不应注册 OpenApiWebMvcResource");
                    assertEquals(0, context.getBeanNamesForType(SwaggerWelcomeWebMvc.class).length,
                            "dev,demo 演示栈不应注册 SwaggerWelcomeWebMvc");
                });

        openApiContextRunner
                .withPropertyValues(
                        "spring.profiles.active=prod",
                        "S3_ENDPOINT=http://minio:9000",
                        "S3_PUBLIC_ENDPOINT=http://localhost:9000",
                        "S3_BUCKET=lingshu-oa-attachments",
                        "S3_ACCESS_KEY=prod-key",
                        "S3_SECRET_KEY=prod-secret")
                .run(context -> {
                    assertEquals(0, context.getBeanNamesForType(OpenApiWebMvcResource.class).length,
                            "prod profile 不应注册 OpenApiWebMvcResource");
                    assertEquals(0, context.getBeanNamesForType(SwaggerWelcomeWebMvc.class).length,
                            "prod profile 不应注册 SwaggerWelcomeWebMvc");
                });
    }

    private Map<String, Object> loadYaml(String resource) {
        try (InputStream input = new ClassPathResource(resource).getInputStream()) {
            Map<String, Object> loaded = new Yaml().load(input);
            return loaded == null ? Map.of() : loaded;
        } catch (IOException exception) {
            throw new UncheckedIOException("读取配置失败：" + resource, exception);
        }
    }
}
