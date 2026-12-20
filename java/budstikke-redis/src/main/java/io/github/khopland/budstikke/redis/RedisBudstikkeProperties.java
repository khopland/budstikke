package io.github.khopland.budstikke.redis;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Redis Pub/Sub configuration under {@code budstikke.redis}. */
@ConfigurationProperties("budstikke.redis")
public class RedisBudstikkeProperties {
    private String channel = "budstikke:invalidations";
    private int maxMessageBytes = 65_536;

    public String getChannel() { return channel; }
    public void setChannel(String channel) {
        if (channel == null || channel.isBlank()) throw new IllegalArgumentException("budstikke.redis.channel must not be blank");
        this.channel = channel;
    }

    String validatedChannel() {
        if (channel == null || channel.isBlank()) throw new IllegalArgumentException("budstikke.redis.channel must not be blank");
        return channel;
    }

    public int getMaxMessageBytes() { return maxMessageBytes; }
    public void setMaxMessageBytes(int maxMessageBytes) {
        if (maxMessageBytes < 1) throw new IllegalArgumentException("budstikke.redis.max-message-bytes must be positive");
        this.maxMessageBytes = maxMessageBytes;
    }
}
