package io.nevis.search.persistence;

import io.nevis.generated.model.Client;
import io.nevis.generated.model.CreateClientRequest;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;

@Repository
class JdbcClientRepository implements ClientRepository {
    private static final Logger log = LoggerFactory.getLogger(JdbcClientRepository.class);

    private final JdbcOperations db;

    JdbcClientRepository(JdbcOperations db) {
        this.db = db;
    }

    @Override
    public Client create(CreateClientRequest body) {
        String id = UUID.randomUUID().toString();
        List<String> links = Objects.requireNonNullElse(body.getSocialLinks(), List.of());
        db.update("""
                INSERT INTO clients (id, first_name, last_name, email, description, social_links)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, body.getFirstName(), body.getLastName(), body.getEmail(),
                body.getDescription(), links.toArray(String[]::new));
        return new Client(id, body.getFirstName(), body.getLastName(), body.getEmail())
                .description(body.getDescription()).socialLinks(links);
    }

    @Override
    public boolean exists(String client) {
        long started = System.nanoTime();
        Boolean exists = db.queryForObject("SELECT EXISTS(SELECT FROM clients WHERE id=?)", Boolean.class, client);
        log.trace("Client check elapsedMs={}", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return Boolean.TRUE.equals(exists);
    }
}
