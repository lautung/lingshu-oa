package com.lautung.lingshu.oa;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 运行时与基础设施标识（#311）：Spring 前缀、环境变量、默认库名与对象桶都要留在
 * 灵枢办公体系。直接解析打包进 jar 的 YAML，断言的是真正生效的默认值，而不是注释。
 */
class RuntimeIdentifierContractTest {

    @Test
    void baseConfigUsesTheLingshuSpringPrefixAndEnvironmentVariable() {
        Map<String, Object> config = load("application.yml");

        Map<String, Object> lingshu = nestedMap(config, "lingshu");
        Map<String, Object> oa = nestedMap(lingshu, "oa");
        assertEquals("${LINGSHU_OA_PROCESS_DEFINITION_DIR:./data/process-definitions}",
                oa.get("process-definition-dir"));
        assertEquals("${TRUSTED_PROXIES:}", nestedMap(oa, "security").get("trusted-proxies"));
    }

    @Test
    void devProfileUsesTheLingshuDatabaseAndBucket() {
        Map<String, Object> config = load("application-dev.yml");

        String url = String.valueOf(nestedMap(nestedMap(config, "spring"), "datasource").get("url"));
        assertEquals(true, url.matches("^jdbc:postgresql://[^/]+/lingshu_oa(\\?.*)?$"),
                "默认库应为 lingshu_oa：" + url);

        Map<String, Object> attachments = nestedMap(nestedMap(config, "lingshu"), "oa");
        assertEquals("${S3_BUCKET:lingshu-oa-attachments}",
                nestedMap(attachments, "attachments").get("bucket"));
    }

    @Test
    void testProfileUsesTheLingshuDatabase() {
        Map<String, Object> config = load("application-test.yml");

        String url = String.valueOf(nestedMap(nestedMap(config, "spring"), "datasource").get("url"));
        assertEquals(true, url.contains("lingshu_oa_auth"), "H2 库名应为 lingshu_oa_auth：" + url);
    }

    private Map<String, Object> load(String resource) {
        try (InputStream input = new ClassPathResource(resource).getInputStream()) {
            Map<String, Object> loaded = new Yaml().load(input);
            return loaded == null ? Map.of() : loaded;
        } catch (IOException exception) {
            throw new UncheckedIOException("读取配置失败：" + resource, exception);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> nestedMap(Map<String, Object> config, String key) {
        Object value = config.get(key);
        return value instanceof Map ? (Map<String, Object>) value : new LinkedHashMap<>();
    }
}
