package io.nevis.search.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static java.net.http.HttpRequest.BodyPublishers.ofString;
import static java.net.http.HttpResponse.BodyHandlers;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

final class LiveApi implements AutoCloseable {
    static final String CLIENTS = "/clients";
    static final String SEARCH = "/search";
    static final String JSON = "application/json";
    static final String MESSAGE = "message";

    private static final URI BASE = URI.create("http://127.0.0.1:8080");
    private static final int REQUEST_LIMIT = 100;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    // Count requests, including polling, against the same budget for every client ID.
    private final Map<String, AtomicInteger> counts = Map.of(
            CLIENTS, new AtomicInteger(), SEARCH, new AtomicInteger(), DOCUMENTS, new AtomicInteger());

    private static final String DOCUMENTS = "/clients/%s/documents";

    static String documents(String id) {
        return DOCUMENTS.formatted(id);
    }

    void checkReadiness() throws Exception {
        JsonNode health = get("/actuator/health/readiness", 200);
        assertThat(health.path("status").asText()).as("Compose API readiness").isEqualTo("UP");
    }

    JsonNode create(String path, Map<String, ?> fields) throws Exception {
        JsonNode result = post(path, fields, 201);
        assertThat(result.path("id").asText()).as("Created ID for %s", path).isNotBlank();
        fields.forEach((key, value) ->
                assertThat(result.get(key)).as("Returned %s", key).isEqualTo(json.valueToTree(value)));
        return result;
    }

    JsonNode post(String path, Map<String, ?> fields, int status) throws Exception {
        return send(postRequest(path, json.writeValueAsString(fields), JSON), status);
    }

    HttpRequest postRequest(String path, String body, String mediaType) {
        return request(path).header("Content-Type", mediaType).POST(ofString(body)).build();
    }

    JsonNode get(String path, int status) throws Exception {
        return send(request(path).GET().build(), status);
    }

    JsonNode search(String query) throws Exception {
        JsonNode hits = get(SEARCH + "?q=" + URLEncoder.encode(query, UTF_8), 200);
        assertThat(hits.isArray()).as("Search results for %s", query).isTrue();
        return hits;
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(BASE.resolve(path)).header("Accept", JSON)
                .timeout(Duration.ofSeconds(path.endsWith("/documents") ? 300 : 15));
    }

    JsonNode send(HttpRequest request, int expected) throws IOException, InterruptedException {
        String path = request.uri().getPath();
        String endpoint = path.endsWith("/documents") ? DOCUMENTS : path;
        if (counts.containsKey(endpoint)) {
            assertThat(counts.get(endpoint).incrementAndGet()).as("Requests to %s", endpoint)
                    .isLessThanOrEqualTo(REQUEST_LIMIT);
        }
        HttpResponse<String> response = http.send(request, BodyHandlers.ofString(UTF_8));
        assertThat(response.statusCode()).as("%s %s, response %s", request.method(), path,
                response.body().substring(0, Math.min(300, response.body().length()))).isEqualTo(expected);
        var headers = response.headers();
        assertThat(headers.firstValue("Content-Type").orElse("")).startsWith(JSON);
        if (expected == 200 && SEARCH.equals(path)) {
            assertThat(headers.firstValue("Search-Complete")).as("Complete search, reason %s",
                    headers.firstValue("Search-Incomplete-Reason")).contains("true");
            assertThat(headers.firstValue("Search-Incomplete-Reason")).isEmpty();
        }
        if (expected == 405) assertThat(headers.firstValue("Allow").orElse("")).contains("GET");
        if (expected == 415) assertThat(headers.firstValue("Accept").orElse("")).contains(JSON);
        JsonNode body = json.readTree(response.body());
        if (expected == 400 || expected == 404 || expected == 413) {
            assertThat(body.path(MESSAGE).asText()).as("API error message").isNotBlank();
            assertThat(body.size()).as("ApiError only contains message").isEqualTo(1);
        }
        return body;
    }

    @Override
    public void close() {
        http.close();
    }
}
