package io.nevis.search.persistence;

import io.nevis.generated.model.SummaryStatus;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JdbcSummaryRepository implements SummaryRepository {
    private static final Logger log = LoggerFactory.getLogger(JdbcSummaryRepository.class);

    private static final String PENDING = SummaryStatus.PENDING.getValue();
    private static final String FAILED = SummaryStatus.FAILED.getValue();
    private static final String READY = SummaryStatus.READY.getValue();

    private final JdbcOperations db;
    private final SummaryJobProperties settings;

    JdbcSummaryRepository(JdbcOperations db, SummaryJobProperties settings) {
        this.db = db;
        this.settings = settings;
    }

    @Override
    @Transactional
    public Optional<Job> claim() {
        // Retire expired final attempts before leasing another job.
        int expired = db.update("""
                UPDATE documents SET summary_status=?
                WHERE summary_status=? AND next_attempt<=now() AND attempts>=?
                """, FAILED, PENDING, settings.attempts());
        if (expired > 0) log.error("Final summary leases expired count={}", expired);
        var jobs = db.query("""
                UPDATE documents
                SET attempts=attempts+1, next_attempt=now() + ? * interval '1 millisecond'
                WHERE id=(SELECT id FROM documents
                          WHERE summary_status=? AND next_attempt<=now() AND attempts<?
                          ORDER BY next_attempt, id LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING id,content,attempts
                """, (rs, row) -> new Job(rs.getString("id"), rs.getString("content"), rs.getInt("attempts")),
                settings.lease().toMillis(), PENDING, settings.attempts());
        return jobs.stream().findFirst();
    }

    @Override
    public void complete(Job job, String summary) {
        int updated = db.update("""
                UPDATE documents SET summary_status=?, summary=?
                WHERE id=? AND attempts=? AND summary_status=?
                """, READY, summary, job.id(), job.attempt(), PENDING);
        if (updated == 0) {
            log.warn("Stale summary ignored documentId={} attempt={}", job.id(), job.attempt());
        } else {
            log.info("Summary saved documentId={} attempt={}", job.id(), job.attempt());
        }
    }

    @Override
    public void fail(Job job) {
        String status = job.attempt() >= settings.attempts() ? FAILED : PENDING;
        int updated = db.update("""
                UPDATE documents SET summary_status=?, next_attempt=now() + ? * interval '1 millisecond'
                WHERE id=? AND attempts=? AND summary_status=?
                """, status, settings.retryDelay().toMillis(), job.id(), job.attempt(), PENDING);
        if (updated == 0) {
            log.debug("Stale summary failure ignored documentId={} attempt={}", job.id(), job.attempt());
        } else if (FAILED.equals(status)) {
            log.error("Summary attempts exhausted documentId={} attempts={}", job.id(), job.attempt());
        } else {
            log.debug("Summary retry scheduled documentId={} delay={}", job.id(), settings.retryDelay());
        }
    }
}
