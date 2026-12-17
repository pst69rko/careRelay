package com.carerelay.common.audit;

import com.carerelay.common.time.ClinicTime;
import com.carerelay.common.web.TraceIdFilter;
import java.sql.Timestamp;
import java.util.Map;
import java.util.UUID;
import com.carerelay.common.events.LiveHint;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes one audit row per state change, in the caller's transaction. The actor (who did it) and the subject
 * patient (whose record it is) are stored separately so staff-assisted actions keep both identities.
 * Each write also publishes a {@link LiveHint} so connected screens can refresh (F45).
 */
@Component
public class DecisionEventWriter {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final JsonMapper json;
    private final ApplicationEventPublisher events;

    public DecisionEventWriter(JdbcClient jdbc, ClinicTime time, JsonMapper json, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.time = time;
        this.json = json;
        this.events = events;
    }

    public record Event(UUID clinicId, UUID actorId, UUID subjectPatientId, String entityType, UUID entityId,
                        String event, String fromStatus, String toStatus, String reasonCode,
                        Map<String, ?> details) {}

    public void write(Event e) {
        jdbc.sql("""
                INSERT INTO decision_event (clinic_id, actor_id, subject_patient_id, entity_type, entity_id, event,
                  from_status, to_status, reason_code, correlation_id, occurred_at, details)
                VALUES (:clinic, :actor, :subject, :etype, :eid, :event, :from, :to, :reason, :corr, :at,
                  CAST(:details AS jsonb))""")
            .param("clinic", e.clinicId()).param("actor", e.actorId()).param("subject", e.subjectPatientId())
            .param("etype", e.entityType()).param("eid", e.entityId()).param("event", e.event())
            .param("from", e.fromStatus()).param("to", e.toStatus()).param("reason", e.reasonCode())
            .param("corr", TraceIdFilter.currentTraceId()).param("at", Timestamp.from(time.now()))
            .param("details", json.writeValueAsString(e.details() == null ? Map.of() : e.details()))
            .update();
        // Observer: every audited change is also a live-update hint (delivered after commit by the live module)
        events.publishEvent(new LiveHint(e.clinicId(), e.entityType(), e.entityId()));
    }
}
