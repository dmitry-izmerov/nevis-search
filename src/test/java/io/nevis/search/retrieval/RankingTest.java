package io.nevis.search.retrieval;

import io.nevis.search.persistence.SearchCandidate;
import java.util.List;
import org.junit.jupiter.api.Test;

import static io.nevis.search.TestDocuments.PROOF_OF_ADDRESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RankingTest {
    private static final String STATEMENT = "Electricity statement";

    private SearchCandidate row(String id, String text, boolean record, String hint, double v) {
        return new SearchCandidate(id, "c", "test", 1, text, record, hint, v, -1, "pending", null);
    }

    @Test
    void strongestPassageWinsAndReturnsSource() {
        var ranked = new Ranking("Address proof").rank(List.of(
                row("a", "Correspondence", false, "", .7),
                row("a", STATEMENT, true, PROOF_OF_ADDRESS, .24),
                row("b", "Please send address proof", false, "", .31),
                row("c", "Generic", false, PROOF_OF_ADDRESS, .9)));
        assertThat(ranked).extracting(Ranking.Match::method).containsExactly("purpose", "source");
        assertThat(ranked.getFirst().passage().source()).isEqualTo(STATEMENT);
    }

    @Test
    void excludesWeakOrPartialMatches() {
        var weak = row("a", "annual bills", true, "", .489);
        assertThat(new Ranking("bill").rank(List.of(weak))).isEmpty();
        assertThat(new Ranking("how much was paid").rank(List.of(weak))).hasSize(1);
        assertThatThrownBy(() -> new Ranking("...")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void relaxesThresholdOnlyWithCorroborationOrClearSeparation() {
        var ranking = new Ranking("annual income");
        var a = row("a", "Employer confirmation", true, "", .48);
        var b = row("b", "Payroll certificate", true, "", .47);
        assertThat(ranking.rank(List.of(a, b))).isEmpty();
        var c = row("c", "Annual earnings", true, "", .47);
        assertThat(ranking.rank(List.of(a, b, c))).extracting(m -> m.passage().id()).containsExactly("c");
        assertThat(ranking.rank(List.of(a, row("b", "Payroll", true, "", .42)))).hasSize(1);
    }

    @Test
    void ranksRelatedIdentityPurposesAboveUnrelatedFinancialEvidence() {
        var passport = new SearchCandidate("id", "c", "test", 1, "Passport", false,
                "Proof of identity", .22, .808, "pending", null);
        var licence = new SearchCandidate("lic", "c", "test", 1, "Driving licence", true,
                "Proof of identity and address", .32, .691, "pending", null);
        var other = new SearchCandidate("other", "c", "test", 1, "Salary statement", true,
                "Proof of income", .23, .651, "pending", null);
        var matches = new Ranking("proof of ID").rank(List.of(passport, licence, other));
        assertThat(matches).extracting(Ranking.Match::passage).containsExactly(passport, licence);
        assertThat(matches).extracting(Ranking.Match::method).containsOnly("purpose");
        assertThat(new Ranking("proof of ID").rank(List.of(row("id", "Passport", true,
                "Proof of identity", .22)))).isEmpty();
    }

    @Test
    void addingOneWordDoesNotAdmitAWeakUnrelatedMatch() {
        var unrelated = List.of(row("id", "Investment statement", true, "", .4));
        assertThat(new Ranking("lunar mining exploration permit").rank(unrelated)).isEmpty();
        assertThat(new Ranking("lunar mining exploration permit application").rank(unrelated)).isEmpty();
    }

    @Test
    void weakSimilarityAloneCannotPromoteCorrespondence() {
        var request = row("r", "Please send your latest records for the turnover review.", false, "", .485);
        assertThat(new Ranking("business turnover accounts").rank(List.of(request))).isEmpty();
        assertThat(new Ranking("turnover records").rank(List.of(request))).isEmpty();
        assertThat(new Ranking("turnover review").rank(List.of(request))).hasSize(1);
    }
}
