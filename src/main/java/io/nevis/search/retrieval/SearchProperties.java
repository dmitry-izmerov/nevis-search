package io.nevis.search.retrieval;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nevis.search")
public record SearchProperties(
        int workers,
        int queueCapacity,
        int timeoutMs,
        long cacheSize,
        Duration cacheTtl) {
    public SearchProperties {
        if (workers < 1 || queueCapacity < 1 || timeoutMs < 1 || cacheSize < 0
                || cacheTtl == null || cacheTtl.isNegative()) {
            throw new IllegalArgumentException("Invalid search pool, queue, deadline or cache settings");
        }
    }
}
