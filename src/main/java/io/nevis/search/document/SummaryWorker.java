package io.nevis.search.document;

import io.nevis.search.inference.Generator;
import io.nevis.search.persistence.SummaryRepository.Job;
import io.nevis.search.persistence.SummaryRepository;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class SummaryWorker {
    private static final Logger log = LoggerFactory.getLogger(SummaryWorker.class);

    private final SummaryRepository summaries;
    private final Generator generator;
    private final UploadService uploads;

    SummaryWorker(SummaryRepository summaries, Generator generator, UploadService uploads) {
        this.summaries = summaries;
        this.generator = generator;
        this.uploads = uploads;
    }

    @Scheduled(fixedDelayString = "${nevis.summary-poll-ms}")
    void runOnce() {
        if (!uploads.busy()) summaries.claim().ifPresent(this::summarize);
    }

    private void summarize(Job job) {
        // Inference must run outside the claim transaction.
        long started = System.nanoTime();
        log.debug("Summary started documentId={} attempt={}", job.id(), job.attempt());
        String summary;
        try {
            summary = generator.summarize(job.content());
        } catch (RuntimeException error) {
            log.warn("Summary generation failed documentId={} attempt={} error={}", job.id(), job.attempt(),
                    NestedExceptionUtils.getMostSpecificCause(error).getClass().getSimpleName());
            summaries.fail(job);
            return;
        }
        log.debug("Summary generated documentId={} elapsedMs={}", job.id(),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        summaries.complete(job, summary);
    }
}
