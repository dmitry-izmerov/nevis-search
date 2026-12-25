package io.nevis.search.retrieval;

import io.nevis.generated.model.Client;
import io.nevis.generated.model.ClientHit;
import io.nevis.generated.model.DocumentHit;
import io.nevis.generated.model.SearchResult;
import io.nevis.generated.model.SummaryStatus;
import io.nevis.search.inference.Embeddings;
import io.nevis.search.persistence.SearchRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class SearchService implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    private static final String PROMPT = "Instruct: Given a financial advisor’s search, retrieve records that would substantiate "
            + "the requested fact or provide the information sought. Prefer the actual record over correspondence requesting it.\nQuery: ";
    private static final String EMBEDDING_TIMEOUT = "embedding_timeout";
    private static final String EMBEDDING_UNAVAILABLE = "embedding_unavailable";
    private static final String EMBEDDING_BUSY = "embedding_busy";
    private final ThreadPoolExecutor queries;
    private final SearchRepository store;
    private final Embeddings embeddings;
    private final int timeout;

    public record Results(List<SearchResult> hits, String reason) {}
    private record Vector(float[] values, String reason) {}

    public SearchService(SearchRepository store, Embeddings embeddings, SearchProperties settings) {
        this.store = store;
        this.embeddings = embeddings;
        this.timeout = settings.timeoutMs();
        this.queries = new ThreadPoolExecutor(settings.workers(), settings.workers(), 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(settings.queueCapacity()));
    }

    public Results search(String query) {
        long started = System.nanoTime();
        var ranking = new Ranking(query);
        var vector = vector(query);
        List<SearchResult> hits = new ArrayList<>();
        for (Client client : store.clients(query)) hits.add(new ClientHit("client", client));
        for (var match : ranking.rank(store.passages(vector.values()))) {
            var p = match.passage();
            hits.add(new DocumentHit("document", p.id(), p.clientId(), p.title(), p.seq(), p.source(),
                    DocumentHit.MatchedByEnum.fromValue(match.method()), SummaryStatus.fromValue(p.status()))
                    .summary(p.summary()));
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        if (vector.reason() == null) {
            log.debug("Search completed hits={} elapsedMs={}", hits.size(), elapsedMs);
        } else {
            log.warn("Partial search reason={} hits={} elapsedMs={}", vector.reason(), hits.size(), elapsedMs);
        }
        return new Results(hits, vector.reason());
    }

    private Vector vector(String query) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
        var task = new FutureTask<>(() -> {
            if (System.nanoTime() - deadline >= 0) throw new TimeoutException();
            return embeddings.embed(PROMPT + query);
        });
        try {
            queries.execute(task);
            return new Vector(task.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS), null);
        } catch (RejectedExecutionException busy) {
            log.debug("Embedding pool busy active={} queued={}", queries.getActiveCount(), queries.getQueue().size());
            return new Vector(null, EMBEDDING_BUSY);
        } catch (TimeoutException timeout) {
            return new Vector(null, EMBEDDING_TIMEOUT);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Vector(null, EMBEDDING_UNAVAILABLE);
        } catch (ExecutionException unavailable) {
            if (unavailable.getCause() instanceof TimeoutException) return new Vector(null, EMBEDDING_TIMEOUT);
            log.debug("Query embedding failed error={}", unavailable.getCause().getClass().getSimpleName());
            return new Vector(null, EMBEDDING_UNAVAILABLE);
        } finally {
            // Drop expired queued work. Let an in-flight native inference finish safely.
            if (!task.isDone()) {
                task.cancel(false);
                queries.remove(task);
            }
        }
    }

    @Override
    public void close() {
        queries.close();
    }
}
