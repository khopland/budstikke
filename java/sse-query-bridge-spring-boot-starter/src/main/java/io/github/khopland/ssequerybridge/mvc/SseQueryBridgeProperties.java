package io.github.khopland.ssequerybridge.mvc;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration under {@code sse-query-bridge}. */
@ConfigurationProperties("sse-query-bridge")
public class SseQueryBridgeProperties {
    private boolean enabled = true;
    private Provider provider = Provider.MEMORY;
    private String endpoint = "/sse-query-bridge/live";
    /** Shared token secret, at least 32 bytes. Required for every provider except {@code memory}. */
    private String secret;
    private Duration tokenTtl = Duration.ofHours(12);
    private Duration catchUpWindow = Duration.ofSeconds(60);
    private Duration clockSkew = Duration.ofSeconds(2);
    private Duration coalesceWindow = Duration.ofMillis(25);
    private Duration heartbeatInterval = Duration.ofSeconds(15);
    private Duration connectionTimeout = Duration.ofMinutes(30);
    private int maxConnections = 1_000;
    private int maxTokensPerStream = 256;
    private int maxTagsPerToken = 64;
    private int maxTagsPerStream = 1_024;
    private int maxRequestBytes = 262_144;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Provider getProvider() { return provider; }
    public void setProvider(Provider provider) {
        if (provider == null) throw new IllegalArgumentException("provider must not be null");
        this.provider = provider;
    }
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) {
        if (endpoint == null || !endpoint.startsWith("/") || endpoint.length() == 1)
            throw new IllegalArgumentException("endpoint must be an absolute non-root path");
        this.endpoint = endpoint;
    }
    public String getSecret() { return secret; }
    public void setSecret(String secret) { this.secret = secret; }
    public Duration getTokenTtl() { return tokenTtl; }
    public void setTokenTtl(Duration value) { tokenTtl = positive(value, "tokenTtl"); }
    public Duration getCatchUpWindow() { return catchUpWindow; }
    public void setCatchUpWindow(Duration value) { catchUpWindow = positive(value, "catchUpWindow"); }
    public Duration getClockSkew() { return clockSkew; }
    public void setClockSkew(Duration value) {
        if (value == null || value.isNegative()) throw new IllegalArgumentException("clockSkew must not be negative");
        clockSkew = value;
    }
    public Duration getCoalesceWindow() { return coalesceWindow; }
    public void setCoalesceWindow(Duration value) {
        if (value == null || value.isNegative()) throw new IllegalArgumentException("coalesceWindow must not be negative");
        coalesceWindow = value;
    }
    public Duration getHeartbeatInterval() { return heartbeatInterval; }
    public void setHeartbeatInterval(Duration value) { heartbeatInterval = positive(value, "heartbeatInterval"); }
    public Duration getConnectionTimeout() { return connectionTimeout; }
    public void setConnectionTimeout(Duration value) { connectionTimeout = positive(value, "connectionTimeout"); }
    public int getMaxConnections() { return maxConnections; }
    public void setMaxConnections(int value) { maxConnections = positive(value, "maxConnections"); }
    public int getMaxTokensPerStream() { return maxTokensPerStream; }
    public void setMaxTokensPerStream(int value) { maxTokensPerStream = positive(value, "maxTokensPerStream"); }
    public int getMaxTagsPerToken() { return maxTagsPerToken; }
    public void setMaxTagsPerToken(int value) { maxTagsPerToken = positive(value, "maxTagsPerToken"); }
    public int getMaxTagsPerStream() { return maxTagsPerStream; }
    public void setMaxTagsPerStream(int value) { maxTagsPerStream = positive(value, "maxTagsPerStream"); }
    public int getMaxRequestBytes() { return maxRequestBytes; }
    public void setMaxRequestBytes(int value) { maxRequestBytes = positive(value, "maxRequestBytes"); }

    private static int positive(int value, String name) {
        if (value < 1) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }
    private static Duration positive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }

    /** How invalidations reach other nodes. */
    public enum Provider { MEMORY, REDIS }
}
