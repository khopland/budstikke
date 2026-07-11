package com.github.khopland.ssequerybridge.redis;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Redis Stream tuning under {@code sse-query-bridge.redis}. */
@ConfigurationProperties("sse-query-bridge.redis")
public class RedisSseQueryBridgeProperties {
    private String key = RedisStreamSettings.DEFAULT_KEY;
    private long maxLength = 10_000;
    private Duration pollTimeout = Duration.ofSeconds(2);
    private int batchSize = 100;

    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }
    public long getMaxLength() { return maxLength; }
    public void setMaxLength(long maxLength) { this.maxLength = maxLength; }
    public Duration getPollTimeout() { return pollTimeout; }
    public void setPollTimeout(Duration pollTimeout) { this.pollTimeout = pollTimeout; }
    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int batchSize) { this.batchSize = batchSize; }

    RedisStreamSettings toSettings() {
        return new RedisStreamSettings(key, maxLength, pollTimeout, batchSize);
    }
}
