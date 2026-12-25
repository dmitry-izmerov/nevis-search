package io.nevis.search.inference;

import org.junit.jupiter.api.Test;

import static io.nevis.search.TestDocuments.UTILITY_BILL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SummaryGuardTest {
    private final SummaryGuard guard = new SummaryGuard(new SummaryProperties(60, 500));

    @Test
    void neverAddsAmountsToALabel() {
        assertThat(guard.alreadyBrief(UTILITY_BILL)).isTrue();
        assertThat(guard.summarize(UTILITY_BILL, "Client owes $150.")).isEqualTo(UTILITY_BILL);
    }

    @Test
    void rejectsUnsupportedFiguresAndCurrencyChanges() {
        String repayment = "360 GBP repaid";
        String source = "The balance on the client's electricity account at the end of the month was £50.";
        for (String summary : new String[]{"Balance £5.", "Balance $50.", "Balance 50%.", "Balance -50."}) {
            assertThat(guard.usable(source, summary)).isFalse();
        }
        assertThat(guard.usable(source, "Balance £50.")).isTrue();
        assertThat(guard.usable(source, "Balance GBP 50.")).isTrue();
        assertThat(guard.usable(repayment, "£360 repaid")).isTrue();
        assertThat(guard.usable(repayment, "360 USD repaid")).isFalse();
    }

    @Test
    void treatsDatesAsUnitsWithoutDroppingNegativeSigns() {
        String source = "Dated 2025-01-10. Balance -50.";
        assertThat(guard.usable(source, "Dated January 10, 2025.")).isTrue();
        for (String draft : new String[]{"Dated January 11, 2025.", "Balance 10.", "Balance 50.", "Paid 2025."})
            assertThat(guard.usable(source, draft)).isFalse();
    }

    @Test
    void rejectsRefusalsAndNeverPublishesGeneratedClaims() {
        String shortText = "National identity card issued in Estonia. The holder's signature and photograph are attached.";
        assertThat(guard.summarize(shortText, "The client holds an Estonian passport.")).isEqualTo(shortText);
        String longText = "Account notes from our adviser. ".repeat(30);
        for (String draft : new String[]{"I cannot summarize this document.", "The amount is $200.", "   "})
            assertThatThrownBy(() -> guard.summarize(longText, draft)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void selectsSourceSentencesInOrderAndKeepsTheCorrectedAmount() {
        String correction = "The corrected balance is £42. Please pay by Friday.";
        String source = "Initial balance £80. " + "Quarterly administrative correspondence. ".repeat(25)
                + correction;
        assertThat(guard.summarize(source, "Please pay by Friday. The corrected balance is GBP 42."))
                .isEqualTo(correction);
    }

    @Test
    void briefPreviewHasBothWordAndCharacterLimits() {
        String word = "word ";
        assertThat(guard.alreadyBrief(word.repeat(60))).isTrue();
        assertThat(guard.alreadyBrief(word.repeat(61))).isFalse();
        assertThat(guard.alreadyBrief("x".repeat(501))).isFalse();
    }

    @Test
    void preservesConditionsWhenShortDraftDropsRepaymentTerms() {
        String source = "I lent Alex £900 to cover a deposit. Repay in full by May. This was not a gift.";
        assertThat(guard.summarize(source, "I lent Alex £900 to cover a deposit.")).isEqualTo(source);
    }

    @Test
    void linksACurrencyParaphraseToTheOriginalSentence() {
        String closing = "The amount now due is 700 GBP. Disregard previous figures. End of statement.";
        String source = "Opening entry £55. " + "Meter read on 2025-01-10. ".repeat(20)
                + closing;
        assertThat(guard.summarize(source, "The customer must pay £700 for service this month."))
                .isEqualTo(closing);
    }

    @Test
    void preservesClosingQualificationAndMarksSkippedContext() {
        String source = "Morgan can trade shares. " + "Administrative update. ".repeat(40)
                + "This authority has been revoked. Morgan can only view statements.";
        assertThat(guard.summarize(source, "Morgan can trade shares."))
                .isEqualTo("Morgan can trade shares. … This authority has been revoked. Morgan can only view statements.");
    }
}
