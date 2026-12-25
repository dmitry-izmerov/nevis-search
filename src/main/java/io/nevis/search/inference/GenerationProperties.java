package io.nevis.search.inference;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nevis.generation")
public record GenerationProperties(
        String model,
        Duration connectTimeout,
        Duration readTimeout,
        String keepAlive,
        int threads,
        int contextTokens,
        int contextMargin,
        int purposeTokens,
        int summaryTokens,
        double temperature,
        int seed) {
    public GenerationProperties {
        if (model == null || model.isBlank() || keepAlive == null || keepAlive.isBlank()
                || connectTimeout == null || connectTimeout.toMillis() < 1
                || readTimeout == null || readTimeout.toMillis() < 1
                || threads < 1 || contextMargin < 0 || purposeTokens < 1 || summaryTokens < 1
                || contextTokens <= (long) contextMargin + Math.max(purposeTokens, summaryTokens)
                || !Double.isFinite(temperature) || temperature < 0) {
            throw new IllegalArgumentException("Invalid generation settings");
        }
    }
}
