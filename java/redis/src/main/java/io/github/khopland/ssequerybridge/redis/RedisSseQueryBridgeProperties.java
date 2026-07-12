package io.github.khopland.ssequerybridge.redis;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Redis Pub/Sub configuration under {@code sse-query-bridge.redis}. */
@ConfigurationProperties("sse-query-bridge.redis")
public class RedisSseQueryBridgeProperties {
    private String channel = "sse-query-bridge:invalidations";

    public String getChannel() { return channel; }
    public void setChannel(String channel) {
        if (channel == null || channel.isBlank()) throw new IllegalArgumentException("sse-query-bridge.redis.channel must not be blank");
        this.channel = channel;
    }

    String validatedChannel() {
        if (channel == null || channel.isBlank()) throw new IllegalArgumentException("sse-query-bridge.redis.channel must not be blank");
        return channel;
    }
}
