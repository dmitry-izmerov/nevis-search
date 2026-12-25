package io.nevis.search.persistence;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nevis.summary")
public record SummaryJobProperties(
        int attempts,
        Duration lease,
        Duration retryDelay) {
    public SummaryJobProperties {
        if (attempts < 1 || lease == null || lease.toMillis() < 1
                || retryDelay == null || retryDelay.isNegative()) {
            throw new IllegalArgumentException("Invalid summary job settings");
        }
    }
}
