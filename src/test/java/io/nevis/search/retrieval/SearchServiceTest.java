package io.nevis.search.retrieval;

import io.nevis.search.persistence.SearchRepository;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SearchServiceTest {
    private static final String TIMEOUT_REASON = "embedding_timeout";

    @Test
    void timedOutQueuedWorkIsRemovedWithoutRunningIt() throws Exception {
        var gate = new CountDownLatch(1);
        var started = new CountDownLatch(2);
        var calls = new AtomicInteger();
        try (var service = new SearchService(mock(SearchRepository.class), q -> {
            started.countDown();
            calls.incrementAndGet();
            try { gate.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return new float[1];
        }, new SearchProperties(2, 8, 50))) {
            try {
                assertThat(service.search("one").reason()).isEqualTo(TIMEOUT_REASON);
                assertThat(service.search("two").reason()).isEqualTo(TIMEOUT_REASON);
                assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
                for (int i=0; i<10; i++)
                    assertThat(service.search("queued").reason()).isEqualTo(TIMEOUT_REASON);
            } finally { gate.countDown(); }
            assertThat(service.search("fresh").reason()).isNull();
            assertThat(calls.get()).isEqualTo(3);
        }
    }
}
