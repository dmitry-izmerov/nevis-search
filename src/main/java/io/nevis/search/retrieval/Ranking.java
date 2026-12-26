package io.nevis.search.retrieval;

import io.nevis.search.persistence.SearchCandidate;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static io.nevis.search.text.TextTokens.words;

final class Ranking {
    private static final Logger log = LoggerFactory.getLogger(Ranking.class);

    record Match(SearchCandidate passage, double score, String method) {}
    private static final int MAX_SHORT_QUERY_WORDS = 4;
    private static final int MIN_SUPPORTING_TERMS = 2;
    private static final double RECORD_FLOOR = .49;
    private static final double PROSE_FLOOR = .50;
    private static final double LONG_QUERY_FLOOR = .385;
    private static final double CORROBORATION_DISCOUNT = .03;
    private static final double MIN_LEADER_SCORE = .46;
    private static final double MIN_LEADER_GAP = .03;
    private static final double MIN_PURPOSE_SIMILARITY = .65;
    private static final double PURPOSE_MARGIN = .04;
    private static final double STRONG_PURPOSE = .80;
    private static final double LENGTH_DISCOUNT = .04;
    private static final double PURPOSE_FLOOR = .85;
    private static final double PURPOSE_BONUS = .02;
    private static final double DIRECT_RECORD_FLOOR = .90;
    private static final double DIRECT_PROSE_FLOOR = .78;

    private static final Set<String> QUESTION_STOP_WORDS = Set.of(
            "what", "who", "how", "can", "are", "was", "did", "does", "which", "where");
    private static final Set<String> OTHER_STOP_WORDS = Set.of(
            "the", "for", "and", "with", "that", "this", "from", "their", "have", "will");
    private static final Set<String> OTHER_QUESTION_WORDS = Set.of("when", "why", "is", "may");

    private final String phrase;
    private final Set<String> terms;
    private final boolean shortQuery;
    private final double longFloor;

    Ranking(String query) {
        var words = words(query);
        if (words.isEmpty()) throw new IllegalArgumentException();
        phrase = phrase(words);
        terms = terms(words);
        boolean question = QUESTION_STOP_WORDS.contains(words.getFirst()) || OTHER_QUESTION_WORDS.contains(words.getFirst());
        shortQuery = words.size() <= MAX_SHORT_QUERY_WORDS && !question;
        // Reduce the threshold gradually for longer phrases, retaining the question threshold.
        longFloor = question ? LONG_QUERY_FLOOR
                : Math.max(LONG_QUERY_FLOOR, RECORD_FLOOR - LENGTH_DISCOUNT * (words.size() - MAX_SHORT_QUERY_WORDS));
    }

    List<Match> rank(List<SearchCandidate> rows) {
        String distinct = distinctLeader(rows);
        var bestPurpose = rows.stream().max(Comparator.comparingDouble(SearchCandidate::purposeSimilarity));
        double purposeThreshold = Math.min(STRONG_PURPOSE,
                bestPurpose.map(SearchCandidate::purposeSimilarity).orElse(-1.0) - PURPOSE_MARGIN);
        var leadingTerms = bestPurpose.map(row -> terms(words(row.hint()))).orElse(Set.of());
        Map<String, Match> best = new HashMap<>();
        for (SearchCandidate row : rows) {
            var match = score(row, row.id().equals(distinct), purposeThreshold, leadingTerms);
            if (match != null) best.merge(row.id(), match, (a, b) -> a.score() >= b.score() ? a : b);
        }
        log.trace("Passages ranked candidates={} matches={}", rows.size(), best.size());
        return best.values().stream().sorted(Comparator.comparingDouble(Match::score).reversed()
                .thenComparing(m -> m.passage().id())).toList();
    }

    // Measure separation from other documents, ignoring sibling passages.
    private String distinctLeader(List<SearchCandidate> rows) {
        if (!shortQuery || terms.size() < MIN_SUPPORTING_TERMS) return null;
        var leader = rows.stream().max(Comparator.comparingDouble(SearchCandidate::similarity)).orElse(null);
        if (leader == null || leader.similarity() < MIN_LEADER_SCORE) return null;
        for (var row : rows) {
            if (!row.id().equals(leader.id()) && leader.similarity() - row.similarity() < MIN_LEADER_GAP) return null;
        }
        return leader.id();
    }

    private Match score(SearchCandidate c, boolean distinct, double purposeThreshold, Set<String> leadingTerms) {
        var words = words(c.source());
        String source = phrase(words);
        boolean direct = source.contains(phrase);
        var purpose = terms(words(c.hint()));
        boolean exactPurpose = c.record() && terms.size() >= MIN_SUPPORTING_TERMS && terms.equals(purpose);
        // Keep a more specific purpose when it includes all the strongest hint's terms.
        boolean extendsLeader = leadingTerms.size() >= MIN_SUPPORTING_TERMS && purpose.containsAll(leadingTerms);
        boolean related = exactPurpose || (!purpose.isEmpty() && c.purposeSimilarity() >= MIN_PURPOSE_SIMILARITY
                && (c.purposeSimilarity() >= purposeThreshold || extendsLeader));
        boolean overlap = !Collections.disjoint(terms, words);
        if (!c.record() && words.size() <= 2 && !direct && !overlap && !related) return null;
        double floor = longFloor;
        if (shortQuery) {
            floor = c.record() ? RECORD_FLOOR : PROSE_FLOOR;
            boolean corroborated = c.record() ? overlap || distinct : words.size() <= MAX_SHORT_QUERY_WORDS && overlap;
            if (terms.size() >= MIN_SUPPORTING_TERMS && corroborated) floor -= CORROBORATION_DISCOUNT;
        }
        double score = c.similarity();
        if (!direct && !related && score < floor) return null;
        if (exactPurpose) {
            int length = words(c.source().split("[.!?;:]", 2)[0]).size();
            score = Math.max(PURPOSE_FLOOR, score) + (c.source().chars().anyMatch(Character::isDigit) ? PURPOSE_BONUS : 0)
                    + PURPOSE_BONUS / (1 + length);
        }
        if (related && !exactPurpose) {
            score = Math.max(score, c.purposeSimilarity() + PURPOSE_BONUS * Math.max(0, score));
        }
        if (direct) score = Math.max(score, c.record() ? DIRECT_RECORD_FLOOR : DIRECT_PROSE_FLOOR);
        if (source.equals(phrase)) score = 1;
        return new Match(c, score, direct ? "source" : related ? "purpose" : "vector");
    }

    private static String phrase(List<String> words) { return " " + String.join(" ", words) + " "; }

    private static Set<String> terms(List<String> words) {
        return words.stream()
                .filter(w -> w.length() > 2 && !QUESTION_STOP_WORDS.contains(w) && !OTHER_STOP_WORDS.contains(w))
                .collect(Collectors.toSet());
    }
}
