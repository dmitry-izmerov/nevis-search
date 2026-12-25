package io.nevis.search.persistence;

import io.nevis.generated.model.Client;
import io.nevis.generated.model.CreateClientRequest;

public interface ClientRepository {
    Client create(CreateClientRequest body);

    boolean exists(String client);
}
