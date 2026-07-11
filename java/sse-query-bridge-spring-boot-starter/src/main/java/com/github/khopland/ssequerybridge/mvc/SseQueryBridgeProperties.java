package com.github.khopland.ssequerybridge.mvc;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;

@ConfigurationProperties("sse-query-bridge")
public class SseQueryBridgeProperties {
    private boolean enabled = true;
    private Provider provider = Provider.MEMORY;
    private String endpoint = "/sse-query-bridge/events";
    private Duration connectionTimeout = Duration.ofMinutes(30);
    private int maxTopicsPerConnection = 32;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Provider getProvider() { return provider; }
    public void setProvider(Provider provider) { this.provider = provider; }
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public Duration getConnectionTimeout() { return connectionTimeout; }
    public void setConnectionTimeout(Duration connectionTimeout) { this.connectionTimeout = connectionTimeout; }
    public int getMaxTopicsPerConnection() { return maxTopicsPerConnection; }
    public void setMaxTopicsPerConnection(int maxTopicsPerConnection) {
        if (maxTopicsPerConnection < 1) throw new IllegalArgumentException("maxTopicsPerConnection must be positive");
        this.maxTopicsPerConnection = maxTopicsPerConnection;
    }

    public enum Provider { MEMORY, REDIS }
}
