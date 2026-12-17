package com.carerelay.common.outbox;

import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Transactional outbox (ADR 0002). A job row is inserted in the same transaction as the business change, so the
 * work is never lost and never runs for a change that rolled back. The dedupe key makes enqueueing idempotent:
 * enqueueing the same logical job twice keeps the first row.
 */
@Component
public class OutboxWriter {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final JsonMapper json;

    public OutboxWriter(JdbcClient jdbc, ClinicTime time, JsonMapper json) {
        this.jdbc = jdbc;
        this.time = time;
        this.json = json;
    }

    public record Job(UUID clinicId, String eventType, String aggregateType, UUID aggregateId, int revision,
                      String dedupeKey, Map<String, ?> payload, Instant dueAt) {
        public static Job now(UUID clinicId, String eventType, String aggregateType, UUID aggregateId,
                              String dedupeKey, Map<String, ?> payload) {
            return new Job(clinicId, eventType, aggregateType, aggregateId, 1, dedupeKey, payload, null);
        }
    }

    /**
     * A message for one user's simulated inbox, delivered by the outbox worker. {@code checkVisitId}, when set,
     * makes delivery recheck relevance: the message is skipped unless that visit is still BOOKED (reminders).
     */
    public boolean notify(UUID clinicId, String eventType, String aggregateType, UUID aggregateId, String dedupeKey,
                          UUID recipientUserId, String title, String body, String link, Instant dueAt,
                          UUID checkVisitId) {
        Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("recipientId", recipientUserId.toString());
        payload.put("title", title);
        payload.put("body", body);
        payload.put("link", link);
        if (checkVisitId != null) payload.put("checkVisitId", checkVisitId.toString());
        return enqueue(new Job(clinicId, eventType, aggregateType, aggregateId, 1, dedupeKey, payload, dueAt));
    }

    /** @return true when a new job was written, false when the dedupe key already existed */
    public boolean enqueue(Job job) {
        Instant due = job.dueAt() == null ? time.now() : job.dueAt();
        return jdbc.sql("""
                INSERT INTO outbox_job (clinic_id, event_type, aggregate_type, aggregate_id, revision, dedupe_key,
                  payload, next_attempt_at)
                VALUES (:clinic, :type, :aggType, :aggId, :rev, :key, CAST(:payload AS jsonb), :due)
                ON CONFLICT (dedupe_key) DO NOTHING""")
                .param("clinic", job.clinicId()).param("type", job.eventType())
                .param("aggType", job.aggregateType()).param("aggId", job.aggregateId())
                .param("rev", job.revision()).param("key", job.dedupeKey())
                .param("payload", json.writeValueAsString(job.payload() == null ? Map.of() : job.payload()))
                .param("due", Timestamp.from(due))
                .update() == 1;
    }
}
