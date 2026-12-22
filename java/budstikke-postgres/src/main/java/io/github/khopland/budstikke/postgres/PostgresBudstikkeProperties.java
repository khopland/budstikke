package io.github.khopland.budstikke.postgres;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Postgres {@code LISTEN}/{@code NOTIFY} configuration under {@code budstikke.postgres}. */
@ConfigurationProperties("budstikke.postgres")
public class PostgresBudstikkeProperties {
    /** Notification channel. Use a different one for each application that shares the database. */
    private String channel = "budstikke_invalidations";
    /**
     * JDBC URL for the bus's own two connections. Set it when the application's DataSource goes through
     * a transaction-pooling proxy such as PgBouncer. Defaults to the DataSource's own settings.
     */
    private String url;
    /** Username for {@code url}. */
    private String username;
    /** Password for {@code url}. */
    private String password;

    public String getChannel() { return channel; }
    public void setChannel(String channel) {
        this.channel = PostgresLiveBus.requireChannel(channel);
    }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
}
