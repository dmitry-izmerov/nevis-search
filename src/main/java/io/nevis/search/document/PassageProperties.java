package io.nevis.search.document;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nevis.passages")
public record PassageProperties(
        int maxTokens,
        int maxPassages,
        int windowTokens,
        int overlapTokens,
        int boundaryLookback,
        int headingWords,
        int headingTokens) {
    public PassageProperties {
        if (maxTokens < 1 || maxPassages < 1 || headingWords < 1 || headingTokens < 1
                || boundaryLookback < 0 || overlapTokens < 0 || windowTokens <= overlapTokens
                || boundaryLookback >= windowTokens - overlapTokens) {
            throw new IllegalArgumentException("Passage windows must advance beyond their overlap");
        }
    }
}
