package com.carerelay.waitlist;

import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff work queue (F30, /admin/tasks): calls for CALL-channel offers plus alerts (late cancellation, overdue
 * review). Accepted and declined call outcomes go through the offer command, so the phone route follows exactly the
 * same queue, deadline and booking rules as the inbox route.
 */
@Service
public class CallTaskService {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final OfferService offers;
    private final DecisionEventWriter audit;

    public CallTaskService(JdbcClient jdbc, ClinicTime time, OfferService offers, DecisionEventWriter audit) {
        this.jdbc = jdbc;
        this.time = time;
        this.offers = offers;
        this.audit = audit;
    }

    public record TaskView(UUID id, String kind, String status, OffsetDateTime dueAt, int attempts, String outcome,
                           UUID offerId, String offerStatus, UUID vacancyId, UUID patientId, String patientAlias,
                           OffsetDateTime slotStart, String doctorName, String entryType, int version,
                           OffsetDateTime createdAt, String note, String phone) {}

    public record TaskList(List<TaskView> items, OffsetDateTime serverNow) {}

    @Transactional(readOnly = true)
    public TaskList list(Actor actor, String status) {
        String filter = status == null || status.isBlank() ? "" : " AND t.status = :status";
        var stmt = jdbc.sql("""
                SELECT t.id, t.kind, t.status, t.due_at, t.attempts, t.outcome, t.offer_id, o.status,
                  COALESCE(t.vacancy_id, o.vacancy_id), t.patient_id, p.display_name, s.start_at, d.display_name, w.type,
                  t.version, t.created_at, t.note, p.whatsapp_number
                FROM call_task t LEFT JOIN offer o ON o.id = t.offer_id LEFT JOIN wait_entry w ON w.id = o.wait_entry_id
                LEFT JOIN vacancy v ON v.id = COALESCE(t.vacancy_id, o.vacancy_id) LEFT JOIN slot s ON s.id = v.slot_id
                LEFT JOIN doctor d ON d.id = s.doctor_id LEFT JOIN patient p ON p.id = t.patient_id
                WHERE t.clinic_id = :clinic""" + filter + " ORDER BY (t.status = 'OPEN') DESC, t.due_at NULLS LAST, t.created_at DESC LIMIT 200")
                .param("clinic", actor.clinicId());
        if (!filter.isEmpty()) stmt = stmt.param("status", status);
        List<TaskView> items = stmt.query((rs, n) -> new TaskView(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getTimestamp(4) == null ? null : time.local(rs.getTimestamp(4).toInstant()),
                rs.getInt(5), rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8),
                rs.getObject(9, UUID.class), rs.getObject(10, UUID.class), rs.getString(11),
                rs.getTimestamp(12) == null ? null : time.local(rs.getTimestamp(12).toInstant()), rs.getString(13),
                rs.getString(14), rs.getInt(15), time.local(rs.getTimestamp(16).toInstant()),
                rs.getString(17), rs.getString(18))).list();
        return new TaskList(items, time.serverNow());
    }

    public record OutcomeResult(UUID taskId, String status, String outcome, UUID appointmentId) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public OutcomeResult recordOutcome(Actor actor, UUID taskId, String outcome) {
        record Row(String kind, String status, UUID offerId, int attempts) {}
        Row t = jdbc.sql("SELECT kind, status, offer_id, attempts FROM call_task WHERE id = ? AND clinic_id = ?")
                .params(taskId, actor.clinicId())
                .query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getObject(3, UUID.class), rs.getInt(4)))
                .optional().orElseThrow(ApiException::notFound);
        if (!"OPEN".equals(t.status())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION, "This task is already closed.");
        }
        if (!"OFFER_CALL".equals(t.kind())) {
            if (!"ACKNOWLEDGED".equals(outcome)) throw ApiException.invalid("outcome", "use ACKNOWLEDGED for alerts");
            jdbc.sql("UPDATE call_task SET status = 'DONE', outcome = ?, assignee_id = ?, version = version + 1, "
                    + "updated_at = now() WHERE id = ?").params(outcome, actor.userId(), taskId).update();
            return new OutcomeResult(taskId, "DONE", outcome, null);
        }
        if (!OfferService.CALL_OUTCOMES.contains(outcome)) throw ApiException.invalid("outcome", "unknown outcome");
        jdbc.sql("UPDATE call_task SET attempts = attempts + 1, assignee_id = ?, outcome = ?, version = version + 1, "
                + "updated_at = now() WHERE id = ?").params(actor.userId(), outcome, taskId).update();
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), null, "CALL_TASK", taskId,
                "CALL_ATTEMPT", "OPEN", "OPEN", outcome, Map.of("attempt", t.attempts() + 1)));
        if (Set.of("REACHED_ACCEPTED", "REACHED_DECLINED").contains(outcome)) {
            OfferService.ReplyResult r = offers.reply(actor, t.offerId(),
                    "REACHED_ACCEPTED".equals(outcome) ? "ACCEPT" : "DECLINE", null, outcome);
            return new OutcomeResult(taskId, "DONE", outcome, r.appointmentId());
        }
        return new OutcomeResult(taskId, "OPEN", outcome, null);
    }
}
