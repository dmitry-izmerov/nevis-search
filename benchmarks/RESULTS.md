# Nevis Search · Local verification

## Review build

Java 25 and Docker Compose on Apple Silicon, CPU only, with 11 logical CPUs and about 7.7 GiB available to Docker. The embedding model remained Qwen3 Embedding 0.6B and the purpose generator remained Qwen2.5 1.5B. Each comparison used fresh PostgreSQL data in the same Compose project on port 8080.

### Retrieval

The [459 cases](review-queries.tsv) use the [first 60 documents](documents.tsv) for 414 searches. The final 45 searches follow ingestion of [18 more documents](review-documents.json). A positive succeeds if at least one labelled document is in the first three. A negative requires no document hits. Literal cases require the intended document first. Partial responses count as failures.

| Check | Published `927cd25` | Review build |
| --- | ---: | ---: |
| Positive, first result correct | 216/292 | 222/292 |
| Positive, top three correct | 236/292 | 239/292 |
| Correctly empty | 89/107 | 92/107 |
| Literal, first result correct | 60/60 | 60/60 |
| Complete responses | 459/459 | 459/459 |

The final Docker image reproduced 171/212, 40/50 and 28/30 positive top-three results across the primary, additional and review groups. Negative results were 52/62, 29/30 and 11/15. The search for “proof of ID” returned a passport copy, the multiline passport and a driving licence. “Address proof” found a freshly uploaded utility bill immediately. “Lunar mining exploration permit application” returned no documents.

These cases informed tuning. Labels for broad queries are incomplete and a top-three hit can coexist with irrelevant results. For example, an authority document appeared for a revocation form, and a mortgage agreement appeared for an approval letter. A separate [24-case check](review-holdout.tsv) written after ranking was frozen returned 13/16 expected documents first and 6/8 correct empty results on the expanded corpus with E2E records. Misses included “government issued identification” and “who is named as keeper”. A blank-line council tax bill and a commercial tariff leaflet were both searchable literally. Neither appeared for “address proof”. A late utility bill following a long preamble matched by purpose on passage three.

### Latency and completion

In the comparison runs, the API ran from checked Gradle distributions in the project Compose service with the query cache disabled. Latencies are nearest-rank P95 measured from the client. The paired checks used two simultaneous requests per round. Counts during upload depend on upload duration.

| Check | Published `927cd25` | Review build |
| --- | ---: | ---: |
| 459 serial searches | 214 ms | 234 ms |
| Paired searches during one 2,000-token upload | 36/36 complete, 200 ms | 36/36 complete, 213 ms |
| All paired checks before, during and after upload | 84/84 complete | 84/84 complete |
| Upload P95, 77 documents after the first | 1.18 s | 1.42 s |
| 2,000-token upload, one trial | 3.29 s | 3.60 s |

The final Docker image also passed 24/24 new paired requests and 24/24 immediate repeats with the default cache. Their respective P95 values were 464 ms and 28 ms. During another upload all 24 paired requests completed, with P95 of 264 ms for 12 new requests and 24 ms for 12 cached ones. Cache hits reuse only the vector. All searches read the current database.

Extra purpose embeddings and coverage add indexing work. No uncached speedup was observed here. The other laptop's high partial rate was not reproduced on this host. These small runs do not establish a production latency guarantee.

### Verification and replay

The clean suite passed 40 tests, including 15 PostgreSQL integration tests. The project Dockerfile built successfully and the 25 HTTP E2E cases passed. The served contract, compiled classes, configuration and migrations were checked against the tested build. The revocation example returned `skipped` with no preview. Short documents were returned verbatim. Existing excerpts differing from the source are withheld.

To repeat the 459 retrieval cases, start with an empty disposable database and run the following command. Each run creates a client and 78 documents. For a separate holdout run, execute the E2E suite once after the replay and use the query and expected document title columns in the holdout file. A dash denotes an expected empty result.

```sh
python3 benchmarks/replay.py http://localhost:8080 --review
```

---

## Historical experiments before review

The remaining sections describe earlier builds, including the retired long-document summary generator. Use the review results above for current behavior.

The revised service uses the same Qwen3 Embedding 0.6B ONNX model and Qwen2.5 1.5B generator. A clean Java 25 build passed 28 tests including live ONNX, HTTP and PostgreSQL integration. The integration suite uses a controlled generator. Separate CPU-only Docker runs exercised the real Ollama model.

## Search quality

The original and revised versions indexed the same 60 synthetic documents in fresh databases. Each received the same 334 primary queries. A hit is at least one expected document among the top three. A correct negative has no document hits. Literal checks require the intended document first. The additional 80 queries were evaluated separately on the same 60 documents. They are exploratory. Some primary results informed tuning, and the labels are incomplete for broad searches.

| Metric | Original | Revised |
|---|---:|---:|
| Positive queries with a top-three hit | 153/212 (72.2%) | 169/212 (79.7%) |
| Positive queries with the first result correct | 140/212 (66.0%) | 154/212 (72.6%) |
| Correct empty searches | 52/62 (83.9%) | 52/62 (83.9%) |
| Literal first matches | 60/60 (100.0%) | 60/60 (100.0%) |
| Original 36 positives from test.tsv | 34/36 (94.4%) | 35/36 (97.2%) |
| Original 12 negatives from test.tsv | 10/12 (83.3%) | 10/12 (83.3%) |
| Additional positive queries | 33/50 (66.0%) | 40/50 (80.0%) |
| Additional negative queries | 28/30 (93.3%) | 28/30 (93.3%) |
| P95 for primary queries | 207.1 ms | 261.9 ms |
| Documents returned across all primary queries | 780 | 808 |

The revised ranking gained 16 primary top-three hits and lost 0. It recovered “passport photocopy”, “financial proxy” and “documentation of fiscal domicile”. The service can now return an indirectly matching short label when a source word supports the match. A record with a strong margin over other documents can qualify at a slightly lower similarity score. Generic text retains the higher threshold. Search still scans every passage. A top-three hit does not establish that the remaining results are relevant.

### Utility bills and misleading context

Both versions found the original utility bill immediately after upload for both literal wording and “address proof”. A second test added 19 variants and five distractors including requests and checklists. The table counts matches anywhere in each result list. For identification and employment the bills themselves are false positives.

| Query | Original bills | Original distractors | Revised bills | Revised distractors |
|---|---:|---:|---:|---:|
| address proof | 15/19 | 3/5 | 15/19 | 3/5 |
| proof of address | 11/19 | 2/5 | 12/19 | 2/5 |
| evidence of where I live | 17/19 | 3/5 | 17/19 | 3/5 |
| proof of employment | 1/19 | 0/5 | 0/19 | 0/5 |
| proof of identification | 3/19 | 1/5 | 2/19 | 1/5 |

The short issuer line and the following label are now considered together. This removed the North Energy bill from employment results. Literal matches still include requests and checklists. A result means the record may be relevant. It does not certify that the document satisfies a verification requirement.

## Upload and search latency

The API received string content in JSON. Each model saw two fresh-client uploads per size with one continuous HTTP reader cycling through ten queries. Ollama used two CPU inference threads in both versions. The smaller string has more distinct headings. This explains why the time does not scale directly with length.

| Metric | Original | Revised |
|---|---:|---:|
| Successful uploads including variants and load checks | 88/88 | 88/88 |
| Total time for 60 initial uploads | 27.71 s | 29.40 s |
| Purpose generation calls on original documents | 25 | 25 |
| 1,000 tokens, 3,162 bytes, mean upload | 7.97 s | 8.56 s |
| 1,000 tokens, mean generation time | 5.47 s | 5.82 s |
| 2,000 tokens, 6,207 bytes, mean upload | 5.55 s | 6.32 s |
| 2,000 tokens, mean generation time | 3.32 s | 3.78 s |
| Search requests started during uploads | 151 | 150 |
| Partial responses during uploads | 0 | 0 |
| Complete search P95 during uploads | 193.8 ms | 247.3 ms |
| Searches finding the new document after upload | 16/16 | 16/16 |
| Peak generator PSS | 1.36 GiB | 1.34 GiB |
| Peak combined PSS | 2.95 GiB | 2.87 GiB |

### Concurrent readers

Each level comprised 80 searches in synchronized bursts after uploads. P95 covers complete responses only. Partial responses carry the reason and any available matches. The queue holds eight waiting requests in addition to two active workers. Its time counts against the 850 ms embedding deadline.

| Readers | Original complete | P95 | Busy / timeout | Revised complete | P95 | Busy / timeout |
|---:|---:|---:|---:|---:|---:|---:|
| 4 | 40/80 | 196.4 ms | 40 / 0 | 80/80 | 382.1 ms | 0 / 0 |
| 8 | 20/80 | 224.6 ms | 60 / 0 | 78/80 | 777.6 ms | 0 / 2 |
| 16 | 10/80 | 189.6 ms | 70 / 0 | 47/80 | 859.8 ms | 30 / 3 |

Waiting improves completion under short bursts and increases latency for queued readers. At eight readers two searches timed out. With sixteen readers, 30 requests hit the queue limit and three timed out. The busiest case still calls for backpressure. These measurements do not certify production capacity.

## Summary quality and delivery

The 15 short cases fit the new 60-word and 500-character preview budget. Their text was returned verbatim, with no generation calls. This preserves facts and conditions on short records. It provides no compression. In the previous version a national ID became a passport and a bank statement acquired an unsupported one-year period. Both now retain the original wording.

Six longer cases used the same full-document model. The guard checks generated figures against the source, ranks original sentences with the draft as a guide and includes the closing sentences when space permits. A refusal or ungrounded draft can fail. The six cases cover a final correction, withdrawn authority, declined renewal, a fee waiver, missing evidence and a revised allocation. Delivery is distinct from factual completeness.

In the initial version, first attempts produced summaries for three of the six longer cases. The validator rejected the other three, including a draft with the correct 742 GBP and a reformatted date. In the revised run all six produced source extracts. A manual check found the following details in the returned text.

| Case | What the revised preview preserved |
|---|---|
| 2,000-token correction | The amount due is 742 GBP. The earlier 25 GBP was excluded. |
| Authority | The customer revoked withdrawal and transfer rights. Morgan retained permission to view balances. |
| Renewal | The customer declined renewal and GBP 7500 was transferred on 2025-03-08. |
| Fee dispute | The £180 fee was waived and no payment was due. |
| Missing evidence | The identity document had not arrived and the application was on hold. |
| Distribution | The revised allocation gives Lee 70% and Kim 30%. |

Several examples included extra introductory material. Closing sentences can be boilerplate, and extracting original wording does not guarantee that all necessary context survives. These checks cover six synthetic documents and do not estimate a general accuracy rate.

The original full-length draft took 77.8 seconds and the validator withheld it. The revised 2,000-token summary took 77.1 seconds and retained the final 742 GBP.

A separate run with normal background processing uploaded the 2,000-token string in 8.61 seconds. The summary became visible through search 79.27 seconds after upload. The short label “Utility bill” appeared verbatim after 2.41 seconds. Both jobs completed on the first attempt.

## Test environment and limits

Apple Silicon, Linux ARM64 Docker, PostgreSQL 17 with pgvector, Java 25, Ollama 0.11.10 and Qwen2.5 1.5B (digest prefix 65ec06548149). Each run used a new application and inference process, two Ollama CPU cores, zero observed VRAM usage, 4,096 context tokens, temperature zero and seed 42. Nearest-rank latency includes localhost HTTP. Combined proportional set size (PSS) includes the API with ONNX, Ollama and PostgreSQL, sampled approximately twice per second. It excludes the Docker VM and can miss transient peaks.

For isolation the main run delayed scheduled summaries and invoked the real summary method separately through a test endpoint. The worker check used a clean database and the production API without instrumentation. The original [replay](replay.py) covers the 48-query subset with different background activity. The [worker smoke test](summary.py) checks immediate search and eventual delivery. An interrupted run lost its disposable database and was excluded. The clean revised run used a fresh database and took place several hours after the original baseline. The comparison covers synthetic cases and only two trials per upload size. Small timing differences may reflect ordinary machine variation.

## Docker Compose verification

I rebuilt the project with `docker compose up --build -d` using the supplied Dockerfile, Compose network, published port and existing named volumes. The database started empty. The ONNX preparation job verified the cached files and the Ollama setup job found Qwen2.5 1.5B locally. Both jobs exited with code 0. No fresh model download was required. The API, PostgreSQL and Ollama reported healthy. The contract served at `/nevis.yaml` matched the source file byte for byte.

The following separate checks used the actual HTTP service with normal background processing, without the instrumentation used for the broader comparison.

- The [summary check](summary.py) returned the final 742 GBP and excluded the earlier amount. The 2,000-token string took 8.59 seconds to upload. Its summary appeared 79.81 seconds later. The short label was preserved exactly.
- While that long summary was pending, five bursts of four simultaneous searches produced 20 complete responses. Five bursts of eight produced 38 complete responses and two explicit partial responses due to embedding timeouts.
- The [replay](replay.py) indexed 60 documents. Both immediate utility-bill searches passed. The original 48 queries yielded 35/36 positive top-three hits and 10/12 correct empty results.
- The 1,000-token upload took 7.83 seconds with 23 complete searches at 213 ms P95. The 2,000-token upload took 2.31 seconds with seven complete searches at 202 ms P95. There were no partial responses during either upload. All eight post-upload checks found the new documents. The second fixture can reuse cached hints for the same client. These small samples cannot establish a size trend.
- Client and document searches succeeded before and after restarting only the API. The replay measured retrieval while summaries were still processing. Its remaining synthetic jobs were removed with the test records. The separate summary check verified delivery.

The API receives both `SEARCH_TIMEOUT_MS` and `SUMMARY_ATTEMPTS` from Compose. Their defaults remain 850 and 3. The configuration was also checked with non-default values using `docker compose config`.

## Live end-to-end verification

The [24 JUnit cases](../src/e2eTest/java/io/nevis/search/e2e/NevisE2ETest.java) passed against the already running Compose API on port 8080 in 97.3 seconds. Gradle reported zero failures, errors or skips. This run used the existing database and both real models. The deployed image predated the latest error-handling and logging changes. For HTTP 405 and 415 the checks cover the status and the `Allow` or `Accept` header, respectively.

| Scenario | Observed result |
| --- | --- |
| Client lookup | Email fragment, full name, description and a Unicode name returned the expected client IDs. |
| Immediate indirect search | Searching for “address proof” returned the newly uploaded “Utility bill” with its original passage. |
| Mixed search | Literal search returned the matching client before document hits and the uploaded bill appeared once. |
| Asynchronous summaries | The short bill retained its exact wording. The 2,000-token statement matched on its last passage and its summary included the corrected 742 GBP. |
| Validation | Invalid requests, unknown owners and size violations returned 400, 404 and 413 with a single error message. |

Every successful search in this run reported `Search-Complete: true`. The suite leaves the service running and does not simulate model outages or concurrent overload. See the [run instructions](../README.md#end-to-end-tests-on-port-8080) to generate a fresh report.
