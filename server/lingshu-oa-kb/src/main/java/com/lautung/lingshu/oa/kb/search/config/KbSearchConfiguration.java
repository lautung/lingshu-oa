package com.lautung.lingshu.oa.kb.search.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 知识库检索配置装配（#651，ADR 0112）：属性前缀 {@code lingshu.oa.kb.search}。
 */
@Configuration
@EnableConfigurationProperties(KbSearchProperties.class)
public class KbSearchConfiguration {
}
