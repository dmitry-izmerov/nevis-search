package io.nevis.search.inference;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nevis.embedding")
public record EmbeddingProperties(
        int maxTokens,
        int intraOpThreads,
        int interOpThreads) {
    public EmbeddingProperties {
        if (maxTokens < 1 || intraOpThreads < 1 || interOpThreads < 1) {
            throw new IllegalArgumentException("Invalid embedding settings");
        }
    }
}
