package io.nevis.search.persistence;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nevis.summary")
public record SummaryJobProperties(
        int attempts,
        Duration lease) {
    public SummaryJobProperties {
        if (attempts < 1 || lease == null || lease.toMillis() < 1) {
            throw new IllegalArgumentException("Invalid summary job settings");
        }
    }
}
