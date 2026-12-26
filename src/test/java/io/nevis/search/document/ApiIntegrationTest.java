package io.nevis.search.document;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nevis.generated.model.CreateDocumentRequest;
import io.nevis.search.inference.Generator;
import io.nevis.search.persistence.DocumentRepository;
import io.nevis.search.persistence.IndexedPassage;
import io.nevis.search.persistence.SummaryRepository;
import java.util.List;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static io.nevis.search.TestDocuments.MONTHLY_STATEMENT;
import static io.nevis.search.TestDocuments.PROOF_OF_ADDRESS;
import static io.nevis.search.TestDocuments.UTILITY_BILL;
import static io.nevis.search.TestDocuments.WRAPPED_BILL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=postgres",
        "spring.datasource.password=itest", "nevis.summary-poll-ms=3600000", "nevis.summary-attempts=2"})
@Import(DocumentTestRepository.class)
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
class ApiIntegrationTest {
    private static final String DESCRIPTION = "advisor";
    private static final String CLIENTS = "/clients";
    private static final String SEARCH = "/search";
    private static final String DOCUMENTS = "/clients/{id}/documents";
    private static final String BILL_WITH_NAME = "Utility bill. John Doe.";
    private static final String ADDRESS_QUERY = "address proof";
    private static final String CORRECTION = "742 GBP";
    private static final String SKIPPED = "skipped";
    private static final String FAILED_STATUS = "failed";
    private static final String COMPLETE_HEADER = "Search-Complete";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private DocumentTestRepository fixtures;

    @Autowired
    private SummaryWorker worker;

    @Autowired
    private DocumentRepository documents;

    @Autowired
    private SummaryRepository summaries;

    @MockitoBean
    private Generator generator;

    private String client;

    @BeforeEach
    void setup() throws Exception {
        when(generator.purpose(anyString())).thenReturn(PROOF_OF_ADDRESS);
        client = create();
    }

    private String create() throws Exception {
        String body = mvc.perform(post(CLIENTS).contentType(APPLICATION_JSON).content("""
                {"first_name":"John","last_name":"Doe","email":"john.doe@neviswealth.com",
                 "description":"%s","social_links":["https://example.org"]}
                """.formatted(DESCRIPTION))).andExpect(status().isCreated()).andExpect(jsonPath("$.social_links[0]").exists())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("id").asText();
    }

    private ResultActions upload(String owner, String text) throws Exception {
        return mvc.perform(post(DOCUMENTS, owner).contentType(APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("title", "Bill", "content", text))));
    }

    private ResultActions search(String query) throws Exception {
        return mvc.perform(get(SEARCH).param("q", query));
    }

    @AfterEach
    void cleanup() {
        fixtures.deleteClient(client);
    }

    @Test
    void validatesBodiesAndLimits() throws Exception {
        mvc.perform(get(SEARCH)).andExpect(status().isBadRequest());
        search("...").andExpect(status().isBadRequest());
        mvc.perform(post(CLIENTS).contentType(APPLICATION_JSON)
                .content("{\"first_name\":\"a\",\"last_name\":\"b\",\"email\":\"bad\"}")).andExpect(status().isBadRequest());
        mvc.perform(post(CLIENTS).contentType(APPLICATION_JSON).content(" ".repeat(65537)))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(post(DOCUMENTS, client).contentType(APPLICATION_JSON)
                .content("{\"title\":\"test\",\"content\":42}")).andExpect(status().isBadRequest());
        upload(client, "  ").andExpect(status().isBadRequest());
        upload(client, "!!!").andExpect(status().isBadRequest());
        upload(client, "###").andExpect(status().isBadRequest());
        upload("unknown", UTILITY_BILL).andExpect(status().isNotFound());
        upload(client, " a".repeat(2001)).andExpect(status().isPayloadTooLarge());
        upload(client, " statement".repeat(950)).andExpect(status().isPayloadTooLarge());
        verifyNoInteractions(generator);
    }

    @Test
    void rejectsInvisibleFieldsAndNormalizesClientNames() throws Exception {
        String space = "\u00a0";
        mvc.perform(post(CLIENTS).contentType(APPLICATION_JSON).content(mapper.writeValueAsBytes(Map.of(
                "first_name", space, "last_name", "Smith", "email", "test@example.org"))))
                .andExpect(status().isBadRequest());
        mvc.perform(post(DOCUMENTS, client).contentType(APPLICATION_JSON).content(mapper.writeValueAsBytes(Map.of(
                "title", space, "content", UTILITY_BILL)))).andExpect(status().isBadRequest());
        upload(client, space).andExpect(status().isBadRequest());
        var result = mvc.perform(post(CLIENTS).contentType(APPLICATION_JSON).content(mapper.writeValueAsBytes(Map.of(
                "first_name", " Clara ", "last_name", space + "Van  Jones ", "email", "clara@example.org"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.first_name").value("Clara"))
                .andExpect(jsonPath("$.last_name").value("Van Jones")).andReturn();
        String id = mapper.readTree(result.getResponse().getContentAsByteArray()).get("id").asText();
        try {
            search(space + "Van Jones" + space + "Clara").andExpect(jsonPath("$[0].client.id").value(id));
        } finally {
            fixtures.deleteClient(id);
        }
    }

    @Test
    void validatesContentBeforeRejectingAnUploadForCapacity() throws Exception {
        when(generator.purpose(UTILITY_BILL)).thenAnswer(call -> {
            upload(client, "x".repeat(9000)).andExpect(status().isPayloadTooLarge());
            upload(client, " a".repeat(2001)).andExpect(status().isPayloadTooLarge());
            upload(client, "###").andExpect(status().isBadRequest());
            upload(client, MONTHLY_STATEMENT).andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "2"))
                    .andExpect(jsonPath("$.message").value("Upload capacity reached"));
            return PROOF_OF_ADDRESS;
        });
        upload(client, UTILITY_BILL).andExpect(status().isCreated());
        verify(generator).purpose(UTILITY_BILL);
        assertThat(fixtures.documentCount(client)).isOne();
    }

    @Test
    void skipsLongPreviewAndKeepsTheCompleteDocumentSearchable() throws Exception {
        String source = "Morgan may transfer GBP 600. Permission revoked. " + "Office note. ".repeat(35);
        upload(client, source).andExpect(status().isCreated());
        worker.runOnce();
        assertThat(fixtures.status(client)).isEqualTo(SKIPPED);
        search("Permission revoked").andExpect(jsonPath("$[0].matched_passage").value(source.strip()))
                .andExpect(jsonPath("$[0].summary_status").value(SKIPPED))
                .andExpect(jsonPath("$[0].summary").doesNotExist());
    }

    @Test
    void withholdsLegacyExcerptsWithoutRewritingStoredData() throws Exception {
        String opening = "Morgan may transfer GBP 600.";
        upload(client, opening + " Permission revoked.").andExpect(status().isCreated());
        fixtures.legacyPreview(client, opening);
        search("Morgan").andExpect(jsonPath("$[0].summary_status").value(SKIPPED))
                .andExpect(jsonPath("$[0].summary").doesNotExist());
        assertThat(fixtures.summaries(client)).containsExactly(opening);
    }

    @Test
    void mixedResultsAndNames() throws Exception {
        upload(client, BILL_WITH_NAME).andExpect(status().isCreated());
        for (String q : List.of("NevisWealth", DESCRIPTION, "john doe", "John  Doe", "doe JOHN")) {
            search(q).andExpect(status().isOk())
                    .andExpect(header().string(COMPLETE_HEADER, Boolean.TRUE.toString()))
                    .andExpect(jsonPath("$[0].type").value("client"));
        }
        search("John Doe").andExpect(jsonPath("$[1].type").value("document"))
                .andExpect(jsonPath("$[1].matched_passage").value(BILL_WITH_NAME));
    }

    @Test
    void failedSecondHintLeavesNoDataOrCacheAndRetryCommitsOnce() throws Exception {
        String text = UTILITY_BILL + "\n\n" + MONTHLY_STATEMENT
                + ". Service address 14 Elm Street, Cambridge. Energy consumed 302 kWh. Total due £69.40.";
        when(generator.purpose(MONTHLY_STATEMENT)).thenThrow(new IllegalStateException()).thenReturn("Proof of income");
        upload(client, text).andExpect(status().isServiceUnavailable());
        assertThat(fixtures.documentCount(client)).isZero();
        upload(client, text).andExpect(status().isCreated()).andExpect(jsonPath("$.summary_status").value("pending"));
        verify(generator, times(2)).purpose(UTILITY_BILL);
        verify(generator, times(2)).purpose(MONTHLY_STATEMENT);
        search(ADDRESS_QUERY).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].matched_passage").value(UTILITY_BILL));
    }

    @Test
    void cachesAValidNoPurposeReplyForTheSameClient() throws Exception {
        when(generator.purpose(UTILITY_BILL)).thenReturn("");
        upload(client, UTILITY_BILL).andExpect(status().isCreated());
        upload(client, UTILITY_BILL).andExpect(status().isCreated());
        verify(generator).purpose(UTILITY_BILL);
    }

    @Test
    void cacheIsScopedToTheClient() throws Exception {
        String other = create();
        try {
            upload(client, UTILITY_BILL).andExpect(status().isCreated());
            upload(client, UTILITY_BILL).andExpect(status().isCreated());
            upload(other, UTILITY_BILL).andExpect(status().isCreated());
            verify(generator, times(2)).purpose(UTILITY_BILL);
        } finally {
            fixtures.deleteClient(other);
        }
    }

    @Test
    void restartCanReclaimAPendingSummaryWithoutLosingContent() throws Exception {
        String text = "Statement " + " net".repeat(1950) + " final correction " + CORRECTION + ".";
        upload(client, text).andExpect(status().isCreated());
        fixtures.expireLease(client, 1);
        worker.runOnce();
        assertThat(fixtures.status(client)).isEqualTo(SKIPPED);
        search(CORRECTION).andExpect(jsonPath("$[0].matched_passage").value(Matchers.containsString(CORRECTION)));
    }

    @Test
    void databaseFailureRollsBackDocument() {
        String content = "text";
        var invalid = new IndexedPassage(content, new float[2], true, "", null);
        assertThatThrownBy(() -> documents.save(client, new CreateDocumentRequest("t", content), List.of(invalid)))
                .isInstanceOf(DataAccessException.class);
        assertThat(fixtures.documentCount(client)).isZero();
    }

    @Test
    void shortPreviewsPreserveEveryCharacterIncludingCorrections() throws Exception {
        String a = UTILITY_BILL + ". Amount GBP 21. Corrected to GBP 0.";
        String b = UTILITY_BILL + ". Amount GBP 78.  ";
        upload(client, a).andExpect(status().isCreated());
        upload(client, b).andExpect(status().isCreated());
        verify(generator, times(1)).purpose(UTILITY_BILL);
        worker.runOnce();
        worker.runOnce();
        assertThat(fixtures.summaries(client)).containsExactlyInAnyOrder(a, b);
    }

    @Test
    void stalePreviewWorkerCannotOverwriteALaterClaim() throws Exception {
        upload(client, UTILITY_BILL).andExpect(status().isCreated());
        var first = summaries.claim().orElseThrow();
        fixtures.expireLease(client, first.attempt());
        var second = summaries.claim().orElseThrow();
        summaries.complete(first, false);
        assertThat(fixtures.status(client)).isEqualTo("pending");
        summaries.complete(second, true);
        assertThat(fixtures.summaries(client)).containsExactly(UTILITY_BILL);
    }

    @Test
    void expiredFinalLeaseStopsWithoutExtraInference() throws Exception {
        upload(client, UTILITY_BILL).andExpect(status().isCreated());
        fixtures.expireLease(client, 2);
        worker.runOnce();
        assertThat(fixtures.status(client))
                .isEqualTo(FAILED_STATUS);
    }

    @Test
    void wrappedLabelKeepsSourceButSharesPurposeAndEmbedding() throws Exception {
        upload(client, WRAPPED_BILL).andExpect(status().isCreated());
        upload(client, UTILITY_BILL).andExpect(status().isCreated());
        verify(generator, times(1)).purpose(UTILITY_BILL);
        assertThat(fixtures.distinctEmbeddings(client)).isOne();
        search(ADDRESS_QUERY).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].matched_passage", Matchers.hasItems(WRAPPED_BILL, UTILITY_BILL)));
    }
}
