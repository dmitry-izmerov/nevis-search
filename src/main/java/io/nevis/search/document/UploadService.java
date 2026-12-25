package io.nevis.search.document;

import io.nevis.generated.model.CreateDocumentRequest;
import io.nevis.generated.model.Document;
import io.nevis.search.persistence.ClientRepository;
import io.nevis.search.persistence.DocumentRepository;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class UploadService {
    private static final Logger log = LoggerFactory.getLogger(UploadService.class);

    private final ClientRepository clients;
    private final DocumentRepository documents;
    private final Indexer indexer;
    private final Semaphore slots;
    private final int capacity;

    UploadService(ClientRepository clients, DocumentRepository documents, Indexer indexer, IndexingProperties settings) {
        this.capacity = settings.concurrentUploads();
        this.slots = new Semaphore(capacity);
        this.clients = clients;
        this.documents = documents;
        this.indexer = indexer;
    }

    public Document upload(String client, CreateDocumentRequest request) {
        long started = System.nanoTime();
        if (!clients.exists(client)) throw new UnknownClient();
        if (!slots.tryAcquire()) throw new Unavailable();
        try {
            Indexer.Index index;
            try {
                index = indexer.prepare(client, request.getContent());
            } catch (ContentTooLargeException | IllegalArgumentException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new Unavailable(e);
            }
            var saved = documents.save(client, request, index.passages());
            indexer.publish(index);
            log.info("Document indexed documentId={} passages={} elapsedMs={}",
                    saved.getId(), index.passages().size(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return saved;
        } finally {
            slots.release();
        }
    }

    boolean busy() { return slots.availablePermits() < capacity; }

    public static class UnknownClient extends RuntimeException {}
    public static class Unavailable extends RuntimeException {
        Unavailable() {}
        Unavailable(Throwable cause) { super(cause); }
    }
}
