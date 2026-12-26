package io.nevis.search.document;

import io.nevis.search.ModelFixture;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static io.nevis.search.TestDocuments.MONTHLY_STATEMENT;
import static io.nevis.search.TestDocuments.UTILITY_BILL;
import static io.nevis.search.TestDocuments.WRAPPED_BILL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = ModelFixture.MODEL_DIR, matches = ".+")
class PassageSplitterTest {
    private static final PassageProperties SETTINGS = new PassageProperties(2000, 512, 180, 20, 40, 12, 32);

    @Test
    void keepsSingleLineHeadingsWithTheFirstField() throws Exception {
        try (var tokenizer = ModelFixture.tokenizer()) {
            var splitter = new PassageSplitter(tokenizer, SETTINGS, 8192);
            for (String text : List.of("Utility bill\nSupply address: 14 Larch Lane.",
                    "Passport\r\nSurname Oakenshaw. Given names Mary Jane.",
                    "Payslip\nGross pay: GBP 3550.")) {
                assertThat(splitter.split(text)).containsExactly(new PassageSplitter.Part(text, true));
                assertThat(splitter.heading(text)).startsWith(text.lines().findFirst().orElseThrow());
            }
            String body = "Supply address: 14 Larch Lane.";
            assertThat(splitter.split("Record ends here.\n" + body)).hasSize(2);
            String separated = UTILITY_BILL + "\n\n" + body;
            assertThat(splitter.split(separated)).containsExactly(new PassageSplitter.Part(separated, true));
        }
    }

    @Test
    void keepsBlankLineTitlesWithTheEvidenceAndSeparatesIndependentSections() throws Exception {
        try (var tokenizer = ModelFixture.tokenizer()) {
            var splitter = new PassageSplitter(tokenizer, SETTINGS, 8192);
            String title = "Council tax bill\n\n";
            String evidence = title + "77 Abbey Road London.";
            String leaflet = title + "General tariff leaflet for empty commercial warehouses.";
            assertThat(splitter.split(evidence)).containsExactly(new PassageSplitter.Part(evidence, true));
            assertThat(splitter.split(leaflet)).containsExactly(new PassageSplitter.Part(leaflet, true));
            assertThat(splitter.heading(leaflet)).isNotEqualTo(splitter.heading(evidence));
            assertThat(splitter.split(UTILITY_BILL + "\n\n" + MONTHLY_STATEMENT + ". New charges.")).hasSize(2);
            assertThat(splitter.split("# Section one\n\n# Section two")).hasSize(2);
        }
    }

    @Test
    void preservesDocumentTypeAfterColonsAndDatesWithinHeadingBudget() throws Exception {
        try (var tokenizer = ModelFixture.tokenizer()) {
            var splitter = new PassageSplitter(tokenizer, SETTINGS, 8192);
            for (String title : List.of("Account Summary: Utility Bill", "Statement Date 2025-06-01 Utility Bill")) {
                String heading = splitter.heading(title + "\nSupply address: 88 Oak Road");
                assertThat(heading).contains("Utility Bill").doesNotContain("88 Oak Road");
            }
        }
    }

    @Test
    void startsANewOpeningAtALateHeadingAfterSingleNewlines() throws Exception {
        try (var tokenizer = ModelFixture.tokenizer()) {
            var splitter = new PassageSplitter(tokenizer, SETTINGS, 8192);
            String evidence = "Utility bill\nSupply address: 10 High Street Cambridge.";
            String content = "Introductory background for the application.\n".repeat(40) + evidence;
            assertThat(splitter.split(content)).contains(new PassageSplitter.Part(evidence, true));
        }
    }

    @Test
    void rejectsContentWithoutAnySearchableWords() throws Exception {
        try (var tokenizer = ModelFixture.tokenizer()) {
            var splitter = new PassageSplitter(tokenizer, SETTINGS, 8192);
            for (String text : List.of("!!!", "###", "… 📝")) {
                assertThatThrownBy(() -> splitter.split(text)).isInstanceOf(IllegalArgumentException.class);
            }
            assertThat(splitter.split("№ 42")).hasSize(1);
            assertThat(splitter.split("中文")).hasSize(1);
        }
    }

    @Test
    void preservesHeadingsAndEnforcesContentLimits() throws Exception {
        try (var tok = ModelFixture.tokenizer()) {
            var split = new PassageSplitter(tok, SETTINGS, 8192);
            assertThat(split.heading("North Energy PLC\nUtility Bill")).isEqualTo("North Energy PLC Utility Bill");
            assertThat(split.heading("Issuer Inc\r\nAnnual statement")).isEqualTo("Issuer Inc Annual statement");
            assertThat(split.heading(MONTHLY_STATEMENT + ". Service address")).isEqualTo(MONTHLY_STATEMENT);
            assertThat(split.split(WRAPPED_BILL)).containsExactly(new PassageSplitter.Part(WRAPPED_BILL, true));
            assertThat(split.heading(WRAPPED_BILL)).isEqualTo(UTILITY_BILL);
            String unicode = "💚 € café 中文";
            assertThat(split.split(unicode).getFirst().text()).isEqualTo(unicode);
            String longText = "🚀 " + " net".repeat(900) + " at the end";
            assertThat(split.split(longText)).allMatch(p -> longText.contains(p.text()));
            assertThat(split.split(longText).getLast().text()).endsWith("at the end");
            String token = " a";
            assertThat(split.split(token.repeat(SETTINGS.maxTokens()))).hasSizeGreaterThan(1);
            assertThatThrownBy(() -> split.split(token.repeat(SETTINGS.maxTokens() + 1))).isInstanceOf(ContentTooLargeException.class);
            var tiny = new PassageSplitter(tok, SETTINGS, 4);
            assertThat(tiny.split("éé")).hasSize(1);
            assertThatThrownBy(() -> tiny.split("ééa")).isInstanceOf(ContentTooLargeException.class);
        }
    }
}
