package io.nevis.search.persistence;

import io.nevis.generated.model.CreateDocumentRequest;
import io.nevis.generated.model.Document;
import io.nevis.generated.model.SummaryStatus;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JdbcDocumentRepository implements DocumentRepository {
    private static final Logger log = LoggerFactory.getLogger(JdbcDocumentRepository.class);

    private final JdbcOperations db;

    JdbcDocumentRepository(JdbcOperations db) {
        this.db = db;
    }

    @Override
    @Transactional
    public Document save(String client, CreateDocumentRequest body, List<IndexedPassage> parts) {
        long started = System.nanoTime();
        String id = UUID.randomUUID().toString();
        var created = db.queryForObject("""
                INSERT INTO documents(id,client_id,title,content) VALUES (?,?,?,?) RETURNING created_at
                """, OffsetDateTime.class, id, client, body.getTitle(), body.getContent());
        List<Object[]> rows = new ArrayList<>();
        for (var part : parts) {
            rows.add(new Object[]{id, rows.size() + 1, part.source(),
                    Arrays.toString(part.vector()), part.record(), part.hint(),
                    part.purposeVector() == null ? null : Arrays.toString(part.purposeVector())});
        }
        db.batchUpdate("""
                INSERT INTO passages (document_id, seq, source_text, embedding, is_record, hint, purpose_embedding)
                VALUES (?, ?, ?, ?::vector, ?, ?, ?::vector)
                """, rows);
        log.trace("Document batch inserted rows={} elapsedMs={}", rows.size(),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return new Document(id, client, body.getTitle(), body.getContent(), created, SummaryStatus.PENDING);
    }
}
