package io.nevis.search.document;

import java.util.List;
import org.springframework.jdbc.core.JdbcOperations;

class DocumentTestRepository {
    private final JdbcOperations db;

    DocumentTestRepository(JdbcOperations db) {
        this.db = db;
    }

    void deleteClient(String client) {
        db.update("DELETE FROM passages WHERE document_id IN (SELECT id FROM documents WHERE client_id=?)", client);
        db.update("DELETE FROM documents WHERE client_id=?", client);
        db.update("DELETE FROM clients WHERE id=?", client);
    }

    int documentCount(String client) {
        return db.queryForObject("SELECT count(*) FROM documents WHERE client_id=?", Integer.class, client);
    }

    void expireLease(String client, int attempts) {
        db.update("""
                UPDATE documents SET attempts=?, next_attempt=now()-interval '1 minute' WHERE client_id=?
                """, attempts, client);
    }

    void legacyPreview(String client, String excerpt) {
        db.update("UPDATE documents SET summary_status='ready', summary=? WHERE client_id=?", excerpt, client);
    }

    List<String> summaries(String client) {
        return db.queryForList("SELECT summary FROM documents WHERE client_id=?", String.class, client);
    }

    String status(String client) {
        return db.queryForObject("SELECT summary_status FROM documents WHERE client_id=?", String.class, client);
    }

    int distinctEmbeddings(String client) {
        return db.queryForObject("""
                SELECT count(DISTINCT p.embedding::text) FROM passages p JOIN documents d ON p.document_id=d.id
                WHERE d.client_id=?
                """, Integer.class, client);
    }
}
