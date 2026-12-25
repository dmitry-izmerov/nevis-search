package io.nevis.search.inference;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nevis.summary.preview")
public record SummaryProperties(
        int maxWords,
        int maxCharacters) {
    public SummaryProperties {
        if (maxWords < 1 || maxCharacters < 1) {
            throw new IllegalArgumentException("Summary limits must be positive");
        }
    }
}
