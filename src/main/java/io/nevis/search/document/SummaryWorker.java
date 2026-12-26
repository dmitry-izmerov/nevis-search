package io.nevis.search.document;

import io.nevis.search.inference.SummaryGuard;
import io.nevis.search.persistence.SummaryRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class SummaryWorker {
    private final SummaryRepository summaries;
    private final SummaryGuard guard;

    SummaryWorker(SummaryRepository summaries, SummaryGuard guard) {
        this.summaries = summaries;
        this.guard = guard;
    }

    @Scheduled(fixedDelayString = "${nevis.summary-poll-ms}")
    void runOnce() {
        summaries.claim().ifPresent(job -> summaries.complete(job, guard.fits(job.content())));
    }
}
