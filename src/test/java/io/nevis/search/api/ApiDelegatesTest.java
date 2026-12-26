package io.nevis.search.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidTypeIdException;
import io.nevis.generated.model.Client;
import io.nevis.generated.model.ClientHit;
import io.nevis.generated.model.DocumentHit;
import io.nevis.generated.model.SearchResult;
import io.nevis.generated.model.SummaryStatus;
import io.nevis.search.persistence.ClientRepository;
import io.nevis.search.persistence.SearchRepository;
import io.nevis.search.retrieval.SearchProperties;
import io.nevis.search.retrieval.SearchService;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApiDelegatesTest {
    private static final String FIRST_NAME = "John";

    private static Client client() {
        return new Client("x", FIRST_NAME, "Doe", "j@demo.org");
    }

    @Test
    void generatedDiscriminatorRoundTripsAndRejectsUnknownTypes() throws Exception {
        var mapper = new ObjectMapper();
        var type = mapper.getTypeFactory().constructCollectionType(List.class, SearchResult.class);
        List<SearchResult> hits = List.of(new ClientHit("client", client()),
                new DocumentHit("document", "y", "x", "Bill", 1, "source", DocumentHit.MatchedByEnum.SOURCE, SummaryStatus.PENDING));
        String json = mapper.writerFor(type).writeValueAsString(hits);
        assertThat(json).containsOnlyOnce("\"type\":\"client\"").containsOnlyOnce("\"type\":\"document\"");
        List<SearchResult> result = mapper.readValue(json, type);
        assertThat(result).containsExactlyElementsOf(hits);
        for (String invalid : List.of("[{}]", "[{\"type\":\"unknown\"}]")) {
            assertThatThrownBy(() -> mapper.readValue(invalid, type)).isInstanceOf(InvalidTypeIdException.class);
        }
    }

    @Test
    void embeddingFailureKeepsClientAndEmptyResultsExplicitlyPartial() {
        SearchRepository store = mock(SearchRepository.class);
        when(store.clients(FIRST_NAME)).thenReturn(List.of(client()));
        try (var service = new SearchService(store, q -> { throw new IllegalStateException(); }, new SearchProperties(2, 8, 500, 8, Duration.ofMinutes(1)))) {
            var api = new ApiDelegates(mock(ClientRepository.class), null, service);
            for (String q : List.of(FIRST_NAME, "missing")) {
                var response = api.search(q);
                assertThat(response.getHeaders().getFirst("Search-Complete")).isEqualTo("false");
                assertThat(response.getHeaders().getFirst("Search-Incomplete-Reason")).isEqualTo("embedding_unavailable");
                assertThat(response.getBody()).hasSize(q.equals(FIRST_NAME) ? 1 : 0);
            }
            verify(store, times(2)).passages(null);
        }
    }
}
