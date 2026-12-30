# Nevis Search

Search client profiles and plain-text documents through one HTTP endpoint. After a successful upload, a search for **address proof** can find a **utility bill** even if those words never appear together. The API returns the original passage and how it matched.

Java 25 · Spring Boot · Gradle Wrapper · PostgreSQL 17 with pgvector · ONNX Runtime · Ollama

## Hosted demo

The demo environment automatically shuts down after 30 minutes of inactivity. The first request may return HTTP 503 while the application starts. Please allow up to two minutes for startup and retry the request. Subsequent requests should respond normally.

## Assumptions

The assignment specifies the three API operations and gives examples of relevant matches. The following choices cover details the brief leaves open.

- **Workspace and data.** The demo assumes one trusted advisor workspace with synthetic data. Anyone with API access can search all records. Authentication and per-advisor access controls are outside the demo.
- **Document input.** Callers supply extracted plain text in the JSON `content` field. Callers handle PDF parsing or OCR if needed. We expect English text and about 1,000 tokens per document. By default, content must fit both [upload limits](#limits-and-configuration) of 2,000 tokens and 8,192 UTF-8 bytes.
- **Search scope.** Client searches cover names, email and description. Names are trimmed and repeated whitespace is collapsed on creation. Full names match in either order. Matching clients are sorted by ID. Document searches use the content. Titles and social links are metadata. Titles and descriptions share the request size limit. A mixed result lists clients first, then ranked documents with one original passage per document. The advisor decides whether a matching document provides sufficient evidence.
- **Freshness.** Advisors should be able to search a document as soon as the upload returns `201`. Uploads therefore wait for indexing and any required enrichment. If required inference fails, the API returns `503` without saving the document. Optional verbatim previews run after commit and can fail independently.
- **Workload and latency.** We expect more searches than uploads. The collection is small enough to scan every passage and return all matches in one response. The design target is an end-to-end P95 below one second for complete searches with a warm model on CPU. [Benchmarks](benchmarks/RESULTS.md) report partial responses separately. The 850 ms timeout covers only queueing and query embedding.
- **Partial results.** If the query embedding is unavailable, advisors can still use client, literal and stored purpose matches. The API flags the response with `Search-Complete: false`, even when the result list is empty.
- **Local operation.** Initial setup needs internet access to download dependencies and models. Both models then run locally on CPU without hosted AI services or API keys.

## Run locally

Use Docker with Compose v2. The first run downloads images, build dependencies and two model weights. Allow several GB of disk and memory. The reference run used Docker Desktop on Apple Silicon with about 8 GiB allocated to Docker. Use synthetic data only.

```sh
docker compose up --build -d
docker compose ps -a
curl -fsS http://localhost:8080/actuator/health/readiness
```

Wait for the API to be healthy. The one-time `models` and `pull` services should exit with code 0. If downloads stall, inspect `docker compose logs models pull`. Run the same command again to reuse completed downloads. The model bootstrap checks SHA-256 digests for the embedding weights and both tokenizers. The Ollama model tag is checked locally before pulling. The tested tag resolved to `65ec06548149`.

The API binds to localhost. Run `docker compose down` to stop it. PostgreSQL data and models persist in named volumes. The [OpenAPI 3.1 contract](src/main/openapi/nevis.yaml) is also served at [localhost:8080/nevis.yaml](http://localhost:8080/nevis.yaml).

## Try the API

The following example uses curl and jq. All request bodies are JSON. The document's `content` is a string.

```sh
api=http://localhost:8080
client=$(curl -fsS "$api/clients" -H 'Content-Type: application/json' \
  -d '{"first_name":"John","last_name":"Doe","email":"john.doe@neviswealth.com","description":"Retirement planning","social_links":[]}')
id=$(printf '%s' "$client" | jq -r .id)
curl -fsS "$api/clients/$id/documents" -H 'Content-Type: application/json' \
  -d '{"title":"June statement","content":"Utility bill"}'
curl -iG "$api/search" --data-urlencode 'q=NevisWealth'
curl -iG "$api/search" --data-urlencode 'q=address proof'
curl -iG "$api/search" --data-urlencode 'q=utility bill'
```

Both POST operations return 201. Example client search, with shortened IDs for readability.

```json
[
  {
    "type": "client",
    "client": {
      "id": "c1",
      "first_name": "John",
      "last_name": "Doe",
      "email": "john.doe@neviswealth.com",
      "description": "Retirement planning",
      "social_links": []
    }
  }
]
```

An example of the indirect result immediately after upload follows. A literal search for the bill returns the same source with `matched_by` set to `source`.

```json
[
  {
    "type": "document",
    "id": "d1",
    "client_id": "c1",
    "title": "June statement",
    "passage": 1,
    "matched_passage": "Utility bill",
    "matched_by": "purpose",
    "summary_status": "pending"
  }
]
```

Search returns 200 with a typed array, including `[]` for no results. A single query may return both types. The response includes `Search-Complete: true` for a complete search. When embedding is busy, times out or fails, available matches still return with `Search-Complete: false` and `Search-Incomplete-Reason`. These headers also apply to empty arrays.

| Status | Meaning |
| --- | --- |
| 400 | Missing or invalid input, blank text, or no letters or numbers in the query or document content |
| 404 | Unknown client on upload |
| 405 | Unsupported method. Check the Allow header. |
| 406 | The requested response format is unavailable. The body may be empty. |
| 413 | Body, content, token or passage limit exceeded |
| 415 | Use application/json for POST requests. |
| 503 | Upload slot busy or indexing failed. Wait at least the Retry-After interval and use bounded backoff if the next attempt also fails. |

For a known client, content validation runs before admission to the indexing slot. Retry-After gives a minimum delay and does not predict when inference will finish. The HTTP server may reject malformed paths or oversized request lines before the API can return JSON.

## How it works

1. **Contract first.** Gradle validates the assignment contract and generates Spring controllers, delegate interfaces and models under `build/generated/openapi` before compilation. The contract corrects the two request body keys, supplies response descriptions, and names the operations and schemas. Search keeps the original response array and types each item with `oneOf` and a required `type`. The string patterns avoid incompatible generated enum getters. Handwritten delegates validate input and call the services.
2. **Prepare the index.** Split the original text at paragraphs and headings, with overlapping 180-token windows. Keep short headings with the following fields. A new heading after a long preamble can start another section. Two upload workers share the CPU ONNX session with search. Qwen3 Embedding 0.6B supplies passage vectors. A comparison with record, request and heading descriptions selects candidates. Standalone short labels can qualify too. Qwen2.5 1.5B generates compact purposes from at most 12 diverse openings. A valid no-purpose response is allowed.
3. **Commit once.** Embed each nonempty purpose using the same query prompt as search. Store the source, passage and purpose vectors, purpose text and pending preview in one transaction. After commit, cache completed replies by client and exact compact input, including a valid no-purpose decision. If required inference fails, discard staged data. A failed database write rolls back the transaction.
4. **Read without generation.** Match clients by case-insensitive substring. For documents, compare literal phrases, purpose terms and pgvector inner products. Semantic matches compare the query with both the passage and its inferred purpose. A purpose can match different wording if its similarity clears a minimum and is competitive with the strongest purpose. Questions use a lower similarity threshold. For longer phrases the threshold decreases gradually as the word count increases. These heuristics are fallible. There is no domain dictionary. Each document contributes its best source passage, labelled `source`, `purpose` or `vector`. Results are sorted by score then document ID.
5. **Preview after commit.** A worker claims a pending row and copies the original content verbatim if it fits both limits of 60 words and 500 Java characters. Larger documents receive `summary_status: skipped` with no summary. Selecting sentences can lose a revocation or correction, so the worker never calls the LLM. A `ready` preview contains the entire document. A job that exhausts its leases becomes `failed`. The matched passage is always an excerpt of the source and can omit context.

Search embeds at most 256 tokens including instructions. Literal matching uses the whole query. A bounded local cache stores successful query vectors and query strings for up to five minutes by default. Set `QUERY_CACHE_SIZE=0` to disable reuse. Results are always recomputed against the current database. Two search workers accept eight waiting requests. The deadline includes queue time. Expired queued tasks are removed. A native call already in progress can finish after the response returns.

The V2 migration preserves stored documents. Search withholds old excerpts that differ from the source or exceed current preview limits. Existing passages retain their original vectors and have no separate purpose vector until re-ingested. Use a fresh database for benchmark comparisons. Uploads create new records even when repeated.

An Ollama outage leaves existing searches and preview processing available. A newly provisioned Compose stack needs the initial model pull to succeed before the API starts.

## Limits and configuration

The default limits allow up to 2,000 Qwen3 tokens without special tokens and at most 512 passages. The byte limit applies independently to the decoded UTF-8 content. The HTTP body includes the title, JSON escapes and all other fields. Inputs are never silently shortened to fit upload limits.

| Setting | Default | Scope |
| --- | --- | --- |
| `API_PORT` | 8080 | Compose host port |
| `DB_PASSWORD` | local-demo | Local database example only |
| `MAX_CONTENT_BYTES` | 8192 | Decoded document content |
| `MAX_BODY_BYTES` | 65536 | JSON request body |
| `SEARCH_TIMEOUT_MS` | 850 | Queue and query embedding budget |
| `SUMMARY_ATTEMPTS` | 3 | Attempts per summary |
| `SUMMARY_POLL_MS` | 1000 | Delay between summary polls |
| `HINT_CACHE_SIZE` | 512 | Maximum cached purposes per API instance |
| `HINT_CACHE_TTL` | 30m | Expiry after writing a purpose |
| `QUERY_CACHE_SIZE` | 128 | Maximum cached query embeddings per instance |
| `QUERY_CACHE_TTL` | 5m | Query cache lifetime after insertion |
| `SEARCH_WORKERS` | 2 | Concurrent query embeddings |
| `SEARCH_QUEUE_CAPACITY` | 8 | Queued query embeddings |
| `OLLAMA_MODEL` | qwen2.5:1.5b | Model tag used by the pull job and the API |

[application.yaml](src/main/resources/application.yaml) also controls upload concurrency, passage windows, ONNX threads, generation budgets, summary leases and preview limits. Keep the generation model compatible with the bundled tokenizer and chat format. Changes to indexing or embedding settings may require reindexing existing documents.

Copy [.env.example](.env.example) to `.env` before the first start to override Compose settings. The application accepts `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `MODEL_DIR` and `OLLAMA_URL` independently. Supply real secrets externally. For hosted use, mount verified model files, use a persistent PostgreSQL instance with pgvector and a private Ollama endpoint, and protect the API with authentication and advisor access controls. Hosted deployment is outside this project.

## Verification

### End-to-end tests on port 8080

With the [Compose service](#run-locally) healthy on `127.0.0.1:8080` and JDK 25 selected, run this from the project root.

```sh
./gradlew e2eTest
```

The [25-case JUnit suite](src/e2eTest/java/io/nevis/search/e2e/NevisE2ETest.java) sends HTTP requests to the running API. It uses the deployed PostgreSQL database, ONNX model, Ollama model and summary worker. It leaves the containers running. The tests exercise the deployed image, so local source changes only take effect after a rebuild.

**Each successful run adds two synthetic clients and four documents.** Emails and document titles include a run-specific label starting with `e2e-`. There is no delete endpoint. Use a demo database with the default limits and models. The suite identifies its own records by the IDs returned by the API.

| Operation | Checks | Maximum requests per run |
| --- | --- | ---: |
| `POST /clients` | Required and optional fields, Unicode, invalid input, body size and media type | 8 |
| `POST /clients/{id}/documents` | Short and 2,000-token uploads, source preservation, unknown owner, invalid fields, UTF-8 byte and token limits | 10 |
| `GET /search` | Client lookup, literal and indirect matches, mixed results, one hit per document, completion headers, empty results, invalid queries and summary polling | 80 |

The tests search for **address proof** immediately after uploading **Utility bill**. They also check that the [long statement](benchmarks/corrected.txt) is searchable by its final passage and that the final passage contains the corrected amount of 742 GBP. The service skips previews of long statements and preserves the full text of short revocation notices. Summary polling is bounded and counts toward the search request limit. Allow a few minutes on CPU.

See the [recorded verification](benchmarks/RESULTS.md). Gradle reports failures in the terminal and writes an HTML report to `build/reports/tests/e2eTest/index.html`. This task runs on every invocation and is separate from the default `test` task.

### Unit and integration tests

Docker builds run the model-free tests. For development, select JDK 25 in `JAVA_HOME` and run the following from the repository root.

```sh
./gradlew clean test
./verify.sh
```

The first command validates and regenerates the API and runs the fast tests. The second uses Docker and a POSIX shell, prepares the verified local model files and starts a disposable pgvector database. It enables the ONNX and HTTP integration tests, runs a clean Gradle build, and stops the temporary database. The integration suite uses a controlled generator to trigger failure cases. Results are in `build/reports/tests/test/index.html`.

### Larger benchmarks

For live inference with both models, run these scripts with Python 3 against a **disposable** running stack. They create synthetic clients and documents. Start with an empty database for retrieval measurements. Add `--review` to the replay command for the 459-case comparison. Run the summary check separately or let earlier pending jobs finish first.

```sh
python3 benchmarks/replay.py http://localhost:8080
python3 benchmarks/summary.py http://localhost:8080
```

See [measured results and limitations](benchmarks/RESULTS.md). The application targets a modest English-language corpus. It scans passages exactly, which keeps ranking reproducible but increases work linearly with corpus size. A larger deployment needs a measured candidate selection strategy, pagination and admission controls.
