package io.nevis.search.persistence;

import io.nevis.generated.model.CreateDocumentRequest;
import io.nevis.generated.model.Document;
import java.util.List;

public interface DocumentRepository {
    Document save(String client, CreateDocumentRequest body, List<IndexedPassage> parts);
}
