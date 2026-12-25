package io.nevis.search.persistence;

import io.nevis.generated.model.Client;
import java.util.List;

public interface SearchRepository {
    List<Client> clients(String query);

    List<SearchCandidate> passages(float[] query);
}
