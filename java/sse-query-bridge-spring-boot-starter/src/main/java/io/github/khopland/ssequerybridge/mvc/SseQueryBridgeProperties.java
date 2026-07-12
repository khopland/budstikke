package io.github.khopland.ssequerybridge.mvc;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("sse-query-bridge")
public class SseQueryBridgeProperties {
    private boolean enabled = true;
    private Provider provider = Provider.MEMORY;
    private String endpoint = "/sse-query-bridge/events";
    private Duration connectionTimeout = Duration.ofMinutes(30);
    private Duration heartbeatInterval = Duration.ofSeconds(15);
    private int maxTopicsPerConnection = 64;
    private int maxConnections = 1_000;
    private int queueCapacity = 64;
    private int maxRequestTargetBytes = 4_096;
    private int maxEventBytes = 4_096;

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
    public Duration getConnectionTimeout() { return connectionTimeout; }
    public void setConnectionTimeout(Duration value) { connectionTimeout = positive(value, "connectionTimeout"); }
    public Duration getHeartbeatInterval() { return heartbeatInterval; }
    public void setHeartbeatInterval(Duration value) { heartbeatInterval = positive(value, "heartbeatInterval"); }
    public int getMaxTopicsPerConnection() { return maxTopicsPerConnection; }
    public void setMaxTopicsPerConnection(int value) { maxTopicsPerConnection = positive(value, "maxTopicsPerConnection"); }
    public int getMaxConnections() { return maxConnections; }
    public void setMaxConnections(int value) { maxConnections = positive(value, "maxConnections"); }
    public int getQueueCapacity() { return queueCapacity; }
    public void setQueueCapacity(int value) { queueCapacity = positive(value, "queueCapacity"); }
    public int getMaxRequestTargetBytes() { return maxRequestTargetBytes; }
    public void setMaxRequestTargetBytes(int value) { maxRequestTargetBytes = positive(value, "maxRequestTargetBytes"); }
    public int getMaxEventBytes() { return maxEventBytes; }
    public void setMaxEventBytes(int value) { maxEventBytes = positive(value, "maxEventBytes"); }

    private static int positive(int value, String name) {
        if (value < 1) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }
    private static Duration positive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }
    public enum Provider { MEMORY, REDIS }
}
