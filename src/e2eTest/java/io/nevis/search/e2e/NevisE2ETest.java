package io.nevis.search.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static io.nevis.search.e2e.LiveApi.CLIENTS;
import static io.nevis.search.e2e.LiveApi.JSON;
import static io.nevis.search.e2e.LiveApi.MESSAGE;
import static io.nevis.search.e2e.LiveApi.SEARCH;
import static io.nevis.search.e2e.LiveApi.documents;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NevisE2ETest {
    private static final String BILL = "Utility bill";
    private static final String TYPE = "type";
    private static final String CLIENT = "client";
    private static final String DOCUMENT = "document";
    private static final String ID = "id";
    private static final String TITLE = "title";
    private static final String CONTENT = "content";
    private static final String EMAIL = "email";
    private static final String FIRST = "first_name";
    private static final String LAST = "last_name";
    private static final String STATUS = "summary_status";
    private static final String SUMMARY = "summary";
    private static final String PENDING = "pending";
    private static final String SKIPPED = "skipped";
    private static final String READY = "ready";
    private static final String MATCH = "matched_by";
    private static final String PASSAGE = "matched_passage";
    private static final String OWNER = "client_id";
    private static final String SOURCE = "source";
    private static final String MISSING = "Invalid request";
    private static final String PLAIN_TEXT = "text/plain";

    private final LiveApi api = new LiveApi();
    private final String run = "e2e-" + UUID.randomUUID().toString().substring(0, 12);
    private JsonNode client;
    private String uploads;

    @BeforeAll
    void createSyntheticClient() throws Exception {
        api.checkReadiness();
        client = api.create(CLIENTS, Map.of(
                FIRST, "John", LAST, "Doe", EMAIL, run + "@neviswealth.com",
                "description", "Retirement planning. Utility bill review " + run,
                "social_links", List.of("https://example.org/" + run)));
        uploads = documents(client.get(ID).asText());
    }

    @AfterAll
    void close() {
        api.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"NevisWealth", "  jOhN DOE  ", "RETIREMENT PLANNING"})
    void findsTheSameClientByEmailNameAndDescription(String query) throws Exception {
        assertThat(api.search(query)).anySatisfy(hit -> {
            assertThat(hit.path(TYPE).asText()).isEqualTo(CLIENT);
            assertThat(hit.get(CLIENT)).isEqualTo(client);
        });
    }

    @Test
    void createsMinimalUnicodeClientAndFindsItByName() throws Exception {
        String name = "Zoë";
        JsonNode other = api.create(CLIENTS, Map.of(FIRST, name, LAST, run, EMAIL, run + "@example.org"));
        assertThat(other.get(ID)).isNotEqualTo(client.get(ID));
        assertThat(api.search(name + " " + run)).anySatisfy(hit ->
                assertThat(hit.get(CLIENT)).isEqualTo(other));
    }

    @Test
    void rejectsMissingClientFields() throws Exception {
        api.post(CLIENTS, Map.of(FIRST, "Missing"), 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "invalid-email"})
    void rejectsInvalidEmail(String email) throws Exception {
        api.post(CLIENTS, Map.of(FIRST, "Test", LAST, run, EMAIL, email), 400);
    }

    @Test
    void rejectsMalformedJson() throws Exception {
        api.send(api.postRequest(CLIENTS, "{", JSON), 400);
    }

    @Test
    void rejectsOversizedRequestBody() throws Exception {
        JsonNode error = api.send(api.postRequest(CLIENTS, " ".repeat(65_537), JSON), 413);
        assertThat(error.path(MESSAGE).asText()).contains("body");
    }

    @Test
    void advertisesJsonForUnsupportedMediaType() throws Exception {
        api.send(api.postRequest(CLIENTS, "plain", PLAIN_TEXT), 415);
    }

    @Test
    void rejectsUnknownOwner() throws Exception {
        api.post(documents(run), Map.of(TITLE, run, CONTENT, BILL), 404);
    }

    @Test
    void rejectsMissingTitle() throws Exception {
        api.post(uploads, Map.of(CONTENT, BILL), 400);
    }

    @Test
    void rejectsNonStringContent() throws Exception {
        api.post(uploads, Map.of(TITLE, run, CONTENT, 42), 400);
    }

    @Test
    void rejectsBlankContent() throws Exception {
        api.post(uploads, Map.of(TITLE, run, CONTENT, " \n "), 400);
    }

    @Test
    void enforcesDecodedUtf8ByteLimit() throws Exception {
        JsonNode error = api.post(uploads, Map.of(TITLE, run, CONTENT, "é".repeat(4097)), 413);
        assertThat(error.path(MESSAGE).asText()).contains("byte");
    }

    @Test
    void enforcesTokenLimitEvenBelowByteLimit() throws Exception {
        JsonNode error = api.post(uploads, Map.of(TITLE, run, CONTENT, " a".repeat(2001)), 413);
        assertThat(error.path(MESSAGE).asText()).contains("tokens");
    }

    @Test
    void retrievesNewBillImmediatelyByPurposeAndLiteralText() throws Exception {
        JsonNode bill = upload("June statement", BILL);
        var indirect = documentHit(api.search("address proof"), bill);
        assertThat(indirect.path(MATCH).asText()).isIn("purpose", "vector");
        assertThat(indirect.path(PASSAGE).asText()).isEqualTo(BILL);

        JsonNode mixed = api.search(BILL.toLowerCase(Locale.ROOT));
        var direct = documentHit(mixed, bill);
        assertThat(direct.path(MATCH).asText()).isEqualTo(SOURCE);
        assertThat(direct.path(PASSAGE).asText()).isEqualTo(BILL);
        assertThat(direct.path("passage").asInt()).isOne();
        assertThat(mixed).anySatisfy(hit -> assertThat(hit.get(CLIENT)).isEqualTo(client));
        assertThat(mixed).extracting(hit -> hit.path(TYPE).asText()).isSorted();
        assertThat(awaitPreview(bill, BILL, READY).path(SUMMARY).asText()).isEqualTo(BILL);
    }

    @Test
    void indexesTheLastPassageAndWithholdsTheLongPreview() throws Exception {
        String text;
        try (var input = getClass().getResourceAsStream("/corrected.txt")) {
            assertThat(input).as("2,000-token statement fixture").isNotNull();
            text = new String(input.readAllBytes(), UTF_8);
        }
        JsonNode statement = upload("Account correction", text);
        String query = "FinalCorrection";
        var hit = documentHit(api.search(query), statement);
        assertThat(hit.path("passage").asInt()).isGreaterThan(1);
        assertThat(hit.path(PASSAGE).asText()).contains(query);
        assertThat(hit.path(MATCH).asText()).isEqualTo(SOURCE);
        assertThat(hit.path(PASSAGE).asText()).contains("742 GBP");
        assertThat(awaitPreview(statement, query, SKIPPED).has(SUMMARY)).isFalse();
    }

    @Test
    void neverPublishesARevokedAuthorizationInIsolation() throws Exception {
        String reference = "Case" + run.replace("-", "");
        String opening = reference + " Morgan may transfer GBP 600. ";
        String correction = "This authorization is revoked. No transfer is permitted. ";
        var shortLetter = upload("Short correction", opening + correction);
        assertThat(awaitPreview(shortLetter, reference, READY).path(SUMMARY).asText()).isEqualTo(opening + correction);
        var longLetter = upload("Long correction", opening + correction + "Office filing note. ".repeat(24));
        assertThat(awaitPreview(longLetter, reference, SKIPPED).has(SUMMARY)).isFalse();
    }

    @Test
    void returnsAnEmptyArrayForAnUnrelatedQuery() throws Exception {
        assertThat(api.search("Qzxv" + UUID.randomUUID().toString().substring(0, 8))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?q=", "?q=%20%20", "?q=..."})
    void rejectsMissingBlankOrPunctuationOnlyQueries(String suffix) throws Exception {
        assertThat(api.get(SEARCH + suffix, 400).path(MESSAGE).asText()).isEqualTo(MISSING);
    }

    @Test
    void advertisesGetForSearch() throws Exception {
        api.send(api.postRequest(SEARCH, "{}", JSON), 405);
    }

    private JsonNode upload(String title, String text) throws Exception {
        var document = api.create(uploads, Map.of(TITLE, run + " " + title, CONTENT, text));
        assertThat(document.get(OWNER)).isEqualTo(client.get(ID));
        assertThat(document.path(STATUS).asText()).isEqualTo(PENDING);
        assertThat(document.has(SUMMARY)).isFalse();
        OffsetDateTime.parse(document.path("created_at").asText());
        return document;
    }

    private JsonNode documentHit(JsonNode hits, JsonNode expected) {
        var matches = hits.valueStream().filter(hit -> expected.get(ID).equals(hit.get(ID))).toList();
        assertThat(matches).as("Single hit for %s", expected.get(TITLE)).hasSize(1);
        var hit = matches.getFirst();
        assertThat(hit.path(TYPE).asText()).isEqualTo(DOCUMENT);
        assertThat(hit.get(OWNER)).isEqualTo(expected.get(OWNER));
        assertThat(hit.get(TITLE)).isEqualTo(expected.get(TITLE));
        return hit;
    }

    private JsonNode awaitPreview(JsonNode document, String query, String expected) throws Exception {
        int polls = 12;
        for (int attempt = 0; attempt < polls; attempt++) {
            var hit = documentHit(api.search(query), document);
            String status = hit.path(STATUS).asText();
            if (expected.equals(status)) return hit;
            assertThat(status).as("Summary of %s", document.get(TITLE)).isEqualTo(PENDING);
            assertThat(hit.has(SUMMARY)).isFalse();
            Thread.sleep(Duration.ofSeconds(attempt < 3 ? 1 : 5));
        }
        return fail("Summary still pending after " + polls + " polls");
    }
}
