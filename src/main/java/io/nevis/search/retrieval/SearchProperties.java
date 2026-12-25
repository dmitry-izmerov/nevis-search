package io.nevis.search.retrieval;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nevis.search")
public record SearchProperties(
        int workers,
        int queueCapacity,
        int timeoutMs) {
    public SearchProperties {
        if (workers < 1 || queueCapacity < 1 || timeoutMs < 1) {
            throw new IllegalArgumentException("Search pool, queue and deadline must be positive");
        }
    }
}
