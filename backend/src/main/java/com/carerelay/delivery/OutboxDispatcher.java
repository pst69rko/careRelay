package com.carerelay.delivery;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.inbox.InboxWriter;
import com.carerelay.common.outbox.JobHandler;
import com.carerelay.common.outbox.OutboxJob;
import com.carerelay.common.time.ClinicTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Durable outbox worker (F38, spec 10.1). Template Method: the dispatcher owns the fixed lifecycle of every job,
 * the {@link JobHandler} strategies only do the work.
 *
 * <ol>
 *   <li><b>Claim</b> up to 25 due jobs with {@code FOR UPDATE SKIP LOCKED} and commit a 30-second lease, so two
 *       workers (or a restarted one) never run the same job at once, and a crashed worker's jobs come back when
 *       the lease runs out.</li>
 *   <li><b>Run</b> the handler and mark the job DONE (or SKIPPED after a relevance recheck) in one transaction:
 *       the handler's writes and the completion commit together.</li>
 *   <li><b>Retry</b> a failure after 15 s and then 60 s; then mark it FAILED, alert staff and let the handler
 *       compensate ({@link JobHandler#onExhausted}).</li>
 * </ol>
 */
@Component
public class OutboxDispatcher {
    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final JsonMapper json;
    private final InboxWriter inbox;
    private final MeterRegistry meters;
    private final Map<String, JobHandler> handlers = new HashMap<>();
    private final AtomicBoolean paused = new AtomicBoolean(false);

    public OutboxDispatcher(JdbcClient jdbc, TransactionTemplate tx, ClinicTime time, CareRelayProperties props,
                            JsonMapper json, InboxWriter inbox, List<JobHandler> all, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.time = time;
        this.props = props;
        this.json = json;
        this.inbox = inbox;
        this.meters = meters;
        for (JobHandler h : all) {
            for (String type : h.eventTypes()) {
                JobHandler previous = handlers.put(type, h);
                if (previous != null) throw new IllegalStateException("Two handlers for " + type);
            }
        }
    }

    @Scheduled(fixedDelay = 5000, initialDelay = 3000)
    public void tick() {
        if (props.workersEnabled() && !paused.get()) runUntilIdle(10);
    }

    /** Ops control (and the T08 restart exercise): stop or resume claiming. */
    public void setPaused(boolean value) {
        paused.set(value);
    }

    public boolean isPaused() {
        return paused.get();
    }

    /** Runs batches until no due job is left (bounded). @return jobs processed */
    public int runUntilIdle(int maxBatches) {
        int total = 0;
        for (int i = 0; i < maxBatches; i++) {
            List<OutboxJob> batch = claim();
            if (batch.isEmpty()) break;
            batch.forEach(this::run);
            total += batch.size();
        }
        return total;
    }

    /** Step 1: claim with a lease (committed before any work starts). */
    public List<OutboxJob> claim() {
        Instant now = time.now();
        return tx.execute(s -> jdbc.sql("""
                UPDATE outbox_job SET status = 'CLAIMED', lease_until = :lease, attempts = attempts + 1
                WHERE id IN (SELECT id FROM outbox_job
                             WHERE (status = 'PENDING' AND next_attempt_at <= :now)
                                OR (status = 'CLAIMED' AND lease_until < :now)
                             ORDER BY next_attempt_at LIMIT :batch FOR UPDATE SKIP LOCKED)
                RETURNING id, clinic_id, event_type, aggregate_type, aggregate_id, revision, dedupe_key,
                  payload::text, attempts, created_at""")
                .param("lease", Timestamp.from(now.plus(props.outbox().lease())))
                .param("now", Timestamp.from(now)).param("batch", props.outbox().batch())
                .query(this::job).list());
    }

    /** Steps 2 and 3 for one claimed job. */
    public void run(OutboxJob job) {
        JobHandler handler = handlers.get(job.eventType());
        try {
            tx.executeWithoutResult(s -> {
                String status = jdbc.sql("SELECT status FROM outbox_job WHERE id = ? FOR UPDATE").param(job.id())
                        .query(String.class).single();
                if (!"CLAIMED".equals(status)) return; // finished by someone else meanwhile
                if (handler == null) throw new IllegalStateException("No handler for " + job.eventType());
                JobHandler.Outcome outcome = handler.handle(job);
                jdbc.sql("UPDATE outbox_job SET status = ?, done_at = ?, lease_until = NULL, last_error = NULL WHERE id = ?")
                        .params(outcome.name(), Timestamp.from(time.now()), job.id()).update();
            });
            meters.counter("carerelay.outbox.jobs", "type", job.eventType(), "result", "ok").increment();
        } catch (RuntimeException e) {
            meters.counter("carerelay.outbox.jobs", "type", job.eventType(), "result", "error").increment();
            fail(job, handler, e);
        }
    }

    private void fail(OutboxJob job, JobHandler handler, RuntimeException e) {
        List<Duration> standard = props.outbox().retries();
        List<Duration> retries = handler == null ? standard : handler.retries(job, standard);
        String error = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
        if (error.length() > 500) error = error.substring(0, 500);
        final String err = error;
        if (job.attempts() <= retries.size()) {
            Instant next = time.now().plus(retries.get(job.attempts() - 1));
            log.warn("Job {} {} failed (attempt {}), retry at {}: {}", job.eventType(), job.id(), job.attempts(),
                    next, err);
            tx.executeWithoutResult(s -> jdbc.sql("""
                    UPDATE outbox_job SET status = 'PENDING', next_attempt_at = ?, lease_until = NULL, last_error = ?
                    WHERE id = ? AND status = 'CLAIMED'""").params(Timestamp.from(next), err, job.id()).update());
            return;
        }
        log.error("Job {} {} failed permanently: {}", job.eventType(), job.id(), err);
        tx.executeWithoutResult(s -> {
            jdbc.sql("UPDATE outbox_job SET status = 'FAILED', lease_until = NULL, last_error = ? WHERE id = ?")
                    .params(err, job.id()).update();
            inbox.staffAlert(job.clinicId(), "JOB_FAILED:" + job.id(), "Background job failed",
                    job.eventType() + " could not be completed after " + job.attempts() + " attempts.", "/admin/ops");
        });
        if (handler != null) {
            try {
                tx.executeWithoutResult(s -> handler.onExhausted(job));
            } catch (RuntimeException ex) {
                log.error("Compensation for job {} failed", job.id(), ex);
            }
        }
    }

    private OutboxJob job(ResultSet rs, int n) throws SQLException {
        return new OutboxJob(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                rs.getString(4), rs.getObject(5, UUID.class), rs.getInt(6), rs.getString(7),
                json.readTree(rs.getString(8)), rs.getInt(9), rs.getTimestamp(10).toInstant());
    }
}
