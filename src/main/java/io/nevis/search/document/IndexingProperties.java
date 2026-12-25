package io.nevis.search.document;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nevis.indexing")
public record IndexingProperties(
        int concurrentUploads,
        int retryAfterSeconds,
        int workers,
        int maxHints,
        long cacheSize,
        Duration cacheTtl) {
    public IndexingProperties {
        if (concurrentUploads < 1 || retryAfterSeconds < 1 || workers < 1 || maxHints < 1
                || cacheSize < 0 || cacheTtl == null || cacheTtl.isNegative()) {
            throw new IllegalArgumentException("Invalid indexing or hint cache settings");
        }
    }
}
