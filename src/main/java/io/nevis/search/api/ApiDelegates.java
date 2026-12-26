package io.nevis.search.api;

import io.nevis.generated.api.ClientsApiDelegate;
import io.nevis.generated.api.SearchApiDelegate;
import io.nevis.generated.model.Client;
import io.nevis.generated.model.CreateClientRequest;
import io.nevis.generated.model.CreateDocumentRequest;
import io.nevis.generated.model.Document;
import io.nevis.generated.model.SearchResult;
import io.nevis.search.document.UploadService;
import io.nevis.search.persistence.ClientRepository;
import io.nevis.search.retrieval.SearchService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.NativeWebRequest;

import static io.nevis.search.text.TextTokens.WHITESPACE;

@Component
class ApiDelegates implements ClientsApiDelegate, SearchApiDelegate {
    private static final Logger log = LoggerFactory.getLogger(ApiDelegates.class);

    private static final String SEARCH_COMPLETE = "Search-Complete";
    private static final String INCOMPLETE_REASON = "Search-Incomplete-Reason";

    private final ClientRepository clients;
    private final UploadService uploads;
    private final SearchService searches;

    ApiDelegates(ClientRepository clients, UploadService uploads, SearchService searches) {
        this.clients = clients;
        this.uploads = uploads;
        this.searches = searches;
    }

    @Override
    public Optional<NativeWebRequest> getRequest() {
        return Optional.empty();
    }

    @Override
    public ResponseEntity<Client> createClient(CreateClientRequest body) {
        body.setFirstName(normalized(body.getFirstName()));
        body.setLastName(normalized(body.getLastName()));
        required(body.getEmail());
        if (body.getDescription() != null) valid(body.getDescription());
        if (body.getSocialLinks() != null) body.getSocialLinks().forEach(ApiDelegates::valid);
        Client created = clients.create(body);
        log.info("Client created");
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @Override
    public ResponseEntity<Document> uploadDocument(String id, CreateDocumentRequest body) {
        required(body.getTitle());
        required(body.getContent());
        return ResponseEntity.status(HttpStatus.CREATED).body(uploads.upload(id, body));
    }

    @Override
    public ResponseEntity<List<SearchResult>> search(String q) {
        var results = searches.search(normalized(q));
        var response = ResponseEntity.ok().header(SEARCH_COMPLETE, Boolean.toString(results.reason() == null));
        if (results.reason() != null) response.header(INCOMPLETE_REASON, results.reason());
        return response.body(results.hits());
    }

    private static String normalized(String value) {
        required(value);
        return WHITESPACE.matcher(value).replaceAll(" ").strip();
    }

    private static void required(String value) {
        valid(value);
        if (value.isEmpty() || WHITESPACE.matcher(value).matches()) throw new IllegalArgumentException();
    }

    private static void valid(String value) {
        if (value == null || value.indexOf(0) >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(value))
            throw new IllegalArgumentException();
    }
}
