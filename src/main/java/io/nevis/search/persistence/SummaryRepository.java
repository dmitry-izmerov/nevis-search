package io.nevis.search.persistence;

import java.util.Optional;

public interface SummaryRepository {
    record Job(String id, String content, int attempt) {}

    Optional<Job> claim();

    void complete(Job job, String summary);

    void fail(Job job);
}
