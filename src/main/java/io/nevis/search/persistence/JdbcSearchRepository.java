package io.nevis.search.persistence;

import io.nevis.generated.model.Client;
import io.nevis.generated.model.SummaryStatus;
import io.nevis.search.inference.SummaryGuard;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;

import static io.nevis.search.text.TextTokens.WHITESPACE;

@Repository
class JdbcSearchRepository implements SearchRepository {
    private static final Logger log = LoggerFactory.getLogger(JdbcSearchRepository.class);

    private static final String ID = "id";
    private final JdbcOperations db;
    private final SummaryGuard guard;

    JdbcSearchRepository(JdbcOperations db, SummaryGuard guard) {
        this.db = db;
        this.guard = guard;
    }

    @Override
    public List<Client> clients(String q) {
        long started = System.nanoTime();
        String name = WHITESPACE.matcher(q).replaceAll(" ");
        var clients = db.query("""
                SELECT id, first_name, last_name, email, description, social_links FROM clients
                WHERE strpos(lower(regexp_replace(first_name || ' ' || last_name, '[[:space:]]+', ' ', 'g')), lower(?)) > 0
                   OR strpos(lower(regexp_replace(last_name || ' ' || first_name, '[[:space:]]+', ' ', 'g')), lower(?)) > 0
                   OR strpos(lower(email), lower(?)) > 0
                   OR strpos(lower(description), lower(?)) > 0 ORDER BY id
                """, (rs, i) -> new Client(rs.getString(ID), rs.getString("first_name"),
                rs.getString("last_name"), rs.getString("email")).description(rs.getString("description"))
                .socialLinks(Arrays.asList((String[]) rs.getArray("social_links").getArray())), name, name, q, q);
        log.trace("Client lookup rows={} elapsedMs={}", clients.size(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return clients;
    }

    @Override
    public List<SearchCandidate> passages(float[] query) {
        // pgvector's <#> is negative inner product. Preserve the magnitude of averaged vectors.
        long started = System.nanoTime();
        String vector = query == null ? null : Arrays.toString(query);
        var passages = db.query("""
                SELECT d.id, d.client_id, d.title, d.summary_status,
                       CASE WHEN d.summary=d.content THEN d.summary END AS preview,
                       p.seq, p.source_text, p.is_record, p.hint,
                       coalesce(-(p.embedding <#> ?::vector), -1) AS score,
                       coalesce(-(p.purpose_embedding <#> ?::vector), -1) AS purpose_score
                FROM passages p JOIN documents d ON d.id=p.document_id
                ORDER BY d.id, p.seq
                """, (rs, i) -> {
                    String status = rs.getString("summary_status");
                    String preview = rs.getString("preview");
                    // Never expose previously stored excerpts, even after an in-place upgrade.
                    if (SummaryStatus.READY.getValue().equals(status) && (preview == null || !guard.fits(preview))) {
                        status = SummaryStatus.SKIPPED.getValue();
                        preview = null;
                    }
                    return new SearchCandidate(rs.getString(ID), rs.getString("client_id"),
                            rs.getString("title"), rs.getInt("seq"), rs.getString("source_text"),
                            rs.getBoolean("is_record"), rs.getString("hint"), rs.getDouble("score"),
                            rs.getDouble("purpose_score"), status, preview);
                }, vector, vector);
        log.trace("Passages loaded rows={} vectorSearch={} elapsedMs={}", passages.size(), query != null,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return passages;
    }
}
