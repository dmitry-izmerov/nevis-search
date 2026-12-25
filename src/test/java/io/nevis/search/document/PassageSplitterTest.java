package io.nevis.search.document;

import io.nevis.search.ModelFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static io.nevis.search.TestDocuments.MONTHLY_STATEMENT;
import static io.nevis.search.TestDocuments.UTILITY_BILL;
import static io.nevis.search.TestDocuments.WRAPPED_BILL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = ModelFixture.MODEL_DIR, matches = ".+")
class PassageSplitterTest {
    @Test
    void preservesHeadingsAndEnforcesContentLimits() throws Exception {
        try (var tok = ModelFixture.tokenizer()) {
            var settings = new PassageProperties(2000, 512, 180, 20, 40, 12, 32);
            var split = new PassageSplitter(tok, settings, 8192);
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
            assertThat(split.split(token.repeat(settings.maxTokens()))).hasSizeGreaterThan(1);
            assertThatThrownBy(() -> split.split(token.repeat(settings.maxTokens() + 1))).isInstanceOf(ContentTooLargeException.class);
            var tiny = new PassageSplitter(tok, settings, 4);
            assertThat(tiny.split("éé")).hasSize(1);
            assertThatThrownBy(() -> tiny.split("ééa")).isInstanceOf(ContentTooLargeException.class);
        }
    }
}
