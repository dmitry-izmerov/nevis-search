package io.nevis.search.inference;

import org.springframework.stereotype.Component;

import static io.nevis.search.text.TextTokens.WHITESPACE;

/** A preview must preserve every qualification, including those in the middle of a document. */
@Component
public final class SummaryGuard {
    private final SummaryProperties limits;

    public SummaryGuard(SummaryProperties limits) {
        this.limits = limits;
    }

    public boolean fits(String source) {
        return source.length() <= limits.maxCharacters()
                && WHITESPACE.split(source.strip(), limits.maxWords() + 1).length <= limits.maxWords();
    }
}
