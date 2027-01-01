package com.lautung.lingshu.oa.kb.search.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 知识库全文检索与索引同步配置（#651，ADR 0112）：全部可调、有默认值。
 * 分块初始 512 Tokens、重叠 64；Outbox 轮询、批量、重试退避与陈旧锁回收均在此收口。
 */
@ConfigurationProperties(prefix = "lingshu.oa.kb.search")
public class KbSearchProperties {

    private int chunkTokens = 512;
    private int chunkOverlapTokens = 64;
    private int outboxBatchSize = 20;
    private int outboxMaxAttempts = 5;
    private Duration outboxPollInterval = Duration.ofSeconds(5);
    private Duration outboxRetryBase = Duration.ofSeconds(30);
    private Duration outboxRetryMax = Duration.ofHours(1);
    private Duration outboxStaleLock = Duration.ofMinutes(10);
    private boolean outboxSchedulerEnabled = true;

    public int getChunkTokens() {
        return chunkTokens;
    }

    public void setChunkTokens(int chunkTokens) {
        this.chunkTokens = chunkTokens;
    }

    public int getChunkOverlapTokens() {
        return chunkOverlapTokens;
    }

    public void setChunkOverlapTokens(int chunkOverlapTokens) {
        this.chunkOverlapTokens = chunkOverlapTokens;
    }

    public int getOutboxBatchSize() {
        return outboxBatchSize;
    }

    public void setOutboxBatchSize(int outboxBatchSize) {
        this.outboxBatchSize = outboxBatchSize;
    }

    public int getOutboxMaxAttempts() {
        return outboxMaxAttempts;
    }

    public void setOutboxMaxAttempts(int outboxMaxAttempts) {
        this.outboxMaxAttempts = outboxMaxAttempts;
    }

    public Duration getOutboxPollInterval() {
        return outboxPollInterval;
    }

    public void setOutboxPollInterval(Duration outboxPollInterval) {
        this.outboxPollInterval = outboxPollInterval;
    }

    public Duration getOutboxRetryBase() {
        return outboxRetryBase;
    }

    public void setOutboxRetryBase(Duration outboxRetryBase) {
        this.outboxRetryBase = outboxRetryBase;
    }

    public Duration getOutboxRetryMax() {
        return outboxRetryMax;
    }

    public void setOutboxRetryMax(Duration outboxRetryMax) {
        this.outboxRetryMax = outboxRetryMax;
    }

    public Duration getOutboxStaleLock() {
        return outboxStaleLock;
    }

    public void setOutboxStaleLock(Duration outboxStaleLock) {
        this.outboxStaleLock = outboxStaleLock;
    }

    public boolean isOutboxSchedulerEnabled() {
        return outboxSchedulerEnabled;
    }

    public void setOutboxSchedulerEnabled(boolean outboxSchedulerEnabled) {
        this.outboxSchedulerEnabled = outboxSchedulerEnabled;
    }
}
