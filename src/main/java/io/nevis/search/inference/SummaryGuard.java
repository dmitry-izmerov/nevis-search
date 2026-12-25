package io.nevis.search.inference;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static io.nevis.search.text.TextTokens.WHITESPACE;
import static io.nevis.search.text.TextTokens.words;

final class SummaryGuard {
    private static final Logger log = LoggerFactory.getLogger(SummaryGuard.class);

    private static final Pattern SENTENCE = Pattern.compile("(?<=[.!?])\\s+|\\R+");
    private static final Pattern DATE = Pattern.compile("(?i)\\b[A-Z]+ \\d{1,2}, \\d{4}\\b");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM d, uuuu", Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern NUMBER = Pattern.compile(
            "\\b\\d{4}-\\d{2}-\\d{2}\\b|(?:\\p{Sc}|\\b[A-Z]{3} +)?[-+]?\\p{N}+(?:[.,]\\p{N}+)*%?(?: +[A-Z]{3}\\b)?");
    private static final Pattern REFUSAL = Pattern.compile(
            "(?i)\\b(?:I (?:can['’]t|cannot|am unable)|as an AI|no document (?:was )?provided|please provide the document)\\b");

    private static final double MIN_OVERLAP = .35;
    private final SummaryProperties limits;

    SummaryGuard(SummaryProperties limits) {
        this.limits = limits;
    }

    // Never rephrase a document that already fits the preview budget.
    boolean alreadyBrief(String text) {
        return text.length() <= limits.maxCharacters()
                && WHITESPACE.split(text.strip(), limits.maxWords() + 1).length <= limits.maxWords();
    }

    // Only original sentences reach the advisor. A generated answer selects evidence, never rewrites it.
    String summarize(String source, String draft) {
        if (alreadyBrief(source)) return source.strip();
        String selection = draft.replaceAll("(?m)^\\h*\\d+[.)]\\h+", "");
        if (!usable(source, selection)) throw rejected("Unsupported summary");
        var requested = numbers(selection);
        var words = terms(selection);
        var sentences = Arrays.stream(SENTENCE.split(source.strip()))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();

        // Prefer exact numeric evidence over a paraphrase with high word overlap.
        int best = -1;
        double highest = 0;
        for (int i = 0; i < sentences.size(); i++) {
            String sentence = sentences.get(i);
            if (!alreadyBrief(sentence)) continue;
            double score = overlap(sentence, words);
            if (!requested.isEmpty() && !Collections.disjoint(requested, numbers(sentence))) score += 1;
            if (score >= MIN_OVERLAP && score >= highest) {
                best = i;
                highest = score;
            }
        }
        if (best < 0) throw rejected("No grounded summary available");

        // A later qualification or reversal may change the meaning of the selected sentence.
        int closing = Math.max(0, sentences.size() - 2);
        String end = String.join(" ", sentences.subList(closing, sentences.size()));
        String result = best >= closing ? end : sentences.get(best)
                + (best + 1 == closing ? " " : " … ") + end;
        if (!alreadyBrief(result)) result = sentences.get(best);
        if (!numbers(result).containsAll(requested)) throw rejected("Incomplete evidence");
        return result;
    }

    private static IllegalStateException rejected(String reason) {
        log.debug("Summary rejected reason={}", reason);
        return new IllegalStateException(reason);
    }

    private static Set<String> terms(String text) {
        return words(text).stream()
                .filter(w -> w.length() >= 3).collect(Collectors.toSet());
    }

    private static double overlap(String sentence, Set<String> draft) {
        var words = terms(sentence);
        if (words.isEmpty()) return 0;
        long common = words.stream().filter(draft::contains).count();
        return 2.0 * common / (words.size() + draft.size());
    }

    boolean usable(String source, String summary) {
        return !summary.isBlank() && !REFUSAL.matcher(summary).find()
                && numbers(source).containsAll(numbers(summary));
    }

    private static Set<String> numbers(String text) {
        String dates = DATE.matcher(text).replaceAll(m -> {
            try { return LocalDate.parse(m.group(), MONTH).toString(); }
            catch (DateTimeParseException invalid) { return m.group(); }
        });
        String normalized = dates.replaceAll("GBP +(?=[-+]?\\d)", "£")
                .replaceAll("([-+]?\\d+(?:[.,]\\d+)*) +GBP\\b", "£$1");
        return NUMBER.matcher(normalized).results().map(MatchResult::group).collect(Collectors.toSet());
    }
}
