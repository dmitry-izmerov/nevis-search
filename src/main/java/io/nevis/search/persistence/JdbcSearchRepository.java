package io.nevis.search.persistence;

import io.nevis.generated.model.Client;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;

@Repository
class JdbcSearchRepository implements SearchRepository {
    private static final Logger log = LoggerFactory.getLogger(JdbcSearchRepository.class);

    private static final String ID = "id";
    private final JdbcOperations db;

    JdbcSearchRepository(JdbcOperations db) {
        this.db = db;
    }

    @Override
    public List<Client> clients(String q) {
        long started = System.nanoTime();
        var clients = db.query("""
                SELECT id, first_name, last_name, email, description, social_links FROM clients
                WHERE strpos(lower(first_name || ' ' || last_name), lower(?)) > 0
                   OR strpos(lower(email), lower(?)) > 0
                   OR strpos(lower(description), lower(?)) > 0 ORDER BY id
                """, (rs, i) -> new Client(rs.getString(ID), rs.getString("first_name"),
                rs.getString("last_name"), rs.getString("email")).description(rs.getString("description"))
                .socialLinks(Arrays.asList((String[]) rs.getArray("social_links").getArray())), q, q, q);
        log.trace("Client lookup rows={} elapsedMs={}", clients.size(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return clients;
    }

    @Override
    public List<SearchCandidate> passages(float[] query) {
        // pgvector's <#> is negative inner product. Preserve the magnitude of averaged vectors.
        long started = System.nanoTime();
        var passages = db.query("""
                SELECT d.id, d.client_id, d.title, d.summary_status, d.summary,
                       p.seq, p.source_text, p.is_record, p.hint,
                       coalesce(-(p.embedding <#> ?::vector), -1) AS score
                FROM passages p JOIN documents d ON d.id=p.document_id
                ORDER BY d.id, p.seq
                """, (rs, i) -> new SearchCandidate(rs.getString(ID), rs.getString("client_id"),
                rs.getString("title"), rs.getInt("seq"), rs.getString("source_text"),
                rs.getBoolean("is_record"), rs.getString("hint"), rs.getDouble("score"),
                rs.getString("summary_status"), rs.getString("summary")),
                query == null ? null : Arrays.toString(query));
        log.trace("Passages loaded rows={} vectorSearch={} elapsedMs={}", passages.size(), query != null,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return passages;
    }
}
