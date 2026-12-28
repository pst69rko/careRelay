package com.carerelay.disruption;

import com.carerelay.booking.BookingService;
import com.carerelay.booking.DisruptionCaseGuard;
import com.carerelay.booking.ReservationClosed;
import com.carerelay.booking.VisitMoved;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.inbox.InboxWriter;
import com.carerelay.common.outbox.OutboxWriter;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Disruption case worklist (F34). A case is resolved either by a move (staff hold a new time with the case id and
 * confirm: the booking transaction publishes {@link VisitMoved} and this service closes the case in the same
 * commit) or by a provider cancellation with a follow-up outcome. Implements booking's {@link DisruptionCaseGuard}
 * port, so booking can check a case without depending on this module.
 */
@Service
public class CaseService implements DisruptionCaseGuard {
    static final Set<String> CONTACT = Set.of("NOT_CONTACTED", "ATTEMPTED", "REACHED");
    static final Set<String> FOLLOW_UP =
            Set.of("PATIENT_WILL_CALL", "REFERRED_OTHER_DOCTOR", "NO_FURTHER_ACTION", "PATIENT_UNREACHABLE");

    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final BookingService booking;
    private final DecisionEventWriter audit;
    private final OutboxWriter outbox;
    private final InboxWriter inbox;

    public CaseService(JdbcClient jdbc, ClinicTime time, BookingService booking, DecisionEventWriter audit,
                       OutboxWriter outbox, InboxWriter inbox) {
        this.jdbc = jdbc;
        this.time = time;
        this.booking = booking;
        this.audit = audit;
        this.outbox = outbox;
        this.inbox = inbox;
    }

    @Override
    public boolean isOpenCaseFor(UUID clinicId, UUID caseId, UUID visitId) {
        return jdbc.sql("""
                SELECT count(*) FROM disruption_case WHERE id = ? AND clinic_id = ? AND source_visit_id = ?
                  AND status = 'OPEN'""").params(caseId, clinicId, visitId).query(Long.class).single() > 0;
    }

    public record CaseView(UUID id, String status, String contactStatus, String nextAction, UUID ownerId,
                           String ownerLogin, String resolution, String followUpOutcome, UUID visitId,
                           String visitStatus, UUID patientId, String patientAlias, OffsetDateTime startAt,
                           OffsetDateTime endAt, String referenceCode, UUID doctorId, String doctorName,
                           UUID absenceId, String reasonCode, UUID resolvedVisitId, OffsetDateTime resolvedStartAt,
                           UUID proposalId, OffsetDateTime proposalStartAt, OffsetDateTime proposalExpiresAt,
                           OffsetDateTime createdAt, int version) {}

    public record Counts(int open, int moved, int closed) {}

    public record CaseList(List<CaseView> items, Counts counts, OffsetDateTime serverNow) {}

    private static final String SELECT = """
            SELECT c.id, c.status, c.contact_status, c.next_action, c.owner_id, u.login, c.resolution,
              c.follow_up_outcome, a.id, a.status, a.patient_id, p.display_name, a.start_at, a.end_at, a.reference_code,
              d.id, d.display_name, c.absence_id, ab.reason_code, c.resolved_visit_id, ra.start_at,
              r.id, rs.start_at, r.expires_at, c.created_at, c.version
            FROM disruption_case c JOIN appointment a ON a.id = c.source_visit_id JOIN patient p ON p.id = a.patient_id
            JOIN doctor d ON d.id = a.doctor_id JOIN absence ab ON ab.id = c.absence_id
            LEFT JOIN user_account u ON u.id = c.owner_id LEFT JOIN appointment ra ON ra.id = c.resolved_visit_id
            LEFT JOIN reservation r ON r.case_id = c.id AND r.kind = 'PROPOSAL' AND r.state = 'ACTIVE'
            LEFT JOIN slot rs ON rs.id = r.slot_id
            """;

    @Transactional(readOnly = true)
    public CaseList list(Actor actor, String status, UUID absenceId) {
        if (actor.isPatient()) throw ApiException.forbidden();
        StringBuilder where = new StringBuilder(" WHERE c.clinic_id = :clinic");
        if (status != null && !status.isBlank()) where.append(" AND c.status = :status");
        if (absenceId != null) where.append(" AND c.absence_id = :absence");
        if (actor.isDoctor()) where.append(" AND a.doctor_id = :doctor");
        var stmt = jdbc.sql(SELECT + where + " ORDER BY (c.status = 'OPEN') DESC, a.start_at LIMIT 500")
                .param("clinic", actor.clinicId());
        if (status != null && !status.isBlank()) stmt = stmt.param("status", status);
        if (absenceId != null) stmt = stmt.param("absence", absenceId);
        if (actor.isDoctor()) stmt = stmt.param("doctor", actor.doctorId());
        List<CaseView> items = stmt.query(this::map).list();
        // batch progress over the same population, ignoring the status filter (e.g. 18 moved, 4 closed, 3 open)
        String cw = " WHERE c.clinic_id = :clinic" + (absenceId != null ? " AND c.absence_id = :absence" : "")
                + (actor.isDoctor() ? " AND a.doctor_id = :doctor" : "");
        var cs = jdbc.sql("""
                SELECT count(*) FILTER (WHERE c.status = 'OPEN'), count(*) FILTER (WHERE c.resolution = 'MOVED'),
                  count(*) FILTER (WHERE c.resolution = 'CANCELLED_PROVIDER')
                FROM disruption_case c JOIN appointment a ON a.id = c.source_visit_id""" + cw)
                .param("clinic", actor.clinicId());
        if (absenceId != null) cs = cs.param("absence", absenceId);
        if (actor.isDoctor()) cs = cs.param("doctor", actor.doctorId());
        Counts counts = cs.query((rs, n) -> new Counts(rs.getInt(1), rs.getInt(2), rs.getInt(3))).single();
        return new CaseList(items, counts, time.serverNow());
    }

    @Transactional(readOnly = true)
    public CaseView get(Actor actor, UUID id) {
        if (actor.isPatient()) throw ApiException.forbidden();
        CaseView c = jdbc.sql(SELECT + " WHERE c.id = ? AND c.clinic_id = ?").params(id, actor.clinicId())
                .query(this::map).optional().orElseThrow(ApiException::notFound);
        if (actor.isDoctor() && !c.doctorId().equals(actor.doctorId())) throw ApiException.notFound();
        return c;
    }

    public record CasePatch(String contactStatus, String nextAction, UUID ownerId, Integer version) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public CaseView update(Actor actor, UUID id, CasePatch p) {
        CaseView c = lockOpen(actor, id, p.version());
        if (p.contactStatus() != null && !CONTACT.contains(p.contactStatus())) {
            throw ApiException.invalid("contactStatus", "one of " + CONTACT);
        }
        if (p.ownerId() != null && jdbc.sql("SELECT count(*) FROM user_account WHERE id = ? AND clinic_id = ? AND role = 'ADMIN'")
                .params(p.ownerId(), actor.clinicId()).query(Long.class).single() == 0) {
            throw ApiException.invalid("ownerId", "must be a staff member of this clinic");
        }
        jdbc.sql("""
                UPDATE disruption_case SET contact_status = COALESCE(?, contact_status),
                  next_action = COALESCE(?, next_action), owner_id = COALESCE(?, owner_id), version = version + 1,
                  updated_at = now() WHERE id = ?""")
                .params(p.contactStatus(), p.nextAction(), p.ownerId(), id).update();
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), c.patientId(), "CASE", id,
                "CASE_UPDATED", c.contactStatus(), p.contactStatus() == null ? c.contactStatus() : p.contactStatus(),
                null, Map.of()));
        return get(actor, id);
    }

    /** Resolve by provider cancellation: visit DISRUPTED to CANCELLED_PROVIDER, case RESOLVED, patient told. */
    @Transactional(propagation = Propagation.MANDATORY)
    public CaseView resolveByCancel(Actor actor, UUID id, String resolution, String followUp, Integer version) {
        if (!"CANCELLED_PROVIDER".equals(resolution)) {
            throw ApiException.invalid("resolution", "use CANCELLED_PROVIDER here; a move resolves through hold and confirm");
        }
        if (followUp == null || !FOLLOW_UP.contains(followUp)) throw ApiException.invalid("followUpOutcome", "one of " + FOLLOW_UP);
        CaseView c = lockOpen(actor, id, version);
        booking.cancelDisrupted(actor, c.visitId(), "PROVIDER_CANCEL");
        jdbc.sql("""
                UPDATE disruption_case SET status = 'RESOLVED', resolution = 'CANCELLED_PROVIDER', follow_up_outcome = ?,
                  next_action = 'NONE', resolved_at = ?, resolved_by = ?, version = version + 1, updated_at = now()
                WHERE id = ?""").params(followUp, Timestamp.from(time.now()), actor.userId(), id).update();
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), c.patientId(), "CASE", id,
                "CASE_RESOLVED", "OPEN", "RESOLVED", "CANCELLED_PROVIDER", Map.of("followUp", followUp)));
        outbox.notify(actor.clinicId(), "CASE_RESOLVED", "CASE", id, "CASE_RESOLVED:" + id,
                inbox.userOfPatient(c.patientId()), "Visit cancelled by the clinic",
                "Your visit with " + c.doctorName() + " on " + time.label(c.startAt().toInstant())
                        + " is cancelled by the clinic. We are sorry for the trouble.", "/visits/" + c.visitId(),
                null, null);
        return get(actor, id);
    }

    /** Same commit as the booking move: the case closes atomically with the successor visit (spec 6.3). */
    @EventListener
    void on(VisitMoved e) {
        if (e.caseId() == null) return;
        int n = jdbc.sql("""
                UPDATE disruption_case SET status = 'RESOLVED', resolution = 'MOVED', resolved_visit_id = ?,
                  contact_status = 'REACHED', next_action = 'NONE', resolved_at = ?, resolved_by = ?,
                  version = version + 1, updated_at = now()
                WHERE id = ? AND status = 'OPEN'""")
                .params(e.newVisitId(), Timestamp.from(time.now()), e.actorId(), e.caseId()).update();
        if (n == 1) {
            audit.write(new DecisionEventWriter.Event(e.clinicId(), e.actorId(), e.patientId(), "CASE", e.caseId(),
                    "CASE_RESOLVED", "OPEN", "RESOLVED", "MOVED", Map.of("visitId", e.newVisitId().toString())));
        }
    }

    /** P1: a declined or expired proposal routes the case back to staff. */
    @EventListener
    void on(ReservationClosed e) {
        if (!"PROPOSAL".equals(e.kind()) || e.caseId() == null) return;
        jdbc.sql("UPDATE disruption_case SET next_action = ?, version = version + 1, updated_at = now() "
                        + "WHERE id = ? AND status = 'OPEN'")
                .params("RELEASED".equals(e.state()) ? "PROPOSAL_DECLINED" : "PROPOSAL_" + e.state(), e.caseId())
                .update();
    }

    private CaseView lockOpen(Actor actor, UUID id, Integer version) {
        if (!actor.isAdmin()) throw ApiException.forbidden();
        CaseView c = get(actor, id);
        jdbc.sql("SELECT id FROM disruption_case WHERE id = ? FOR UPDATE").param(id).query(UUID.class).single();
        c = get(actor, id);
        if (!"OPEN".equals(c.status())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION, "This case is already resolved.");
        }
        if (version != null && version != c.version()) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCode.STALE_VERSION,
                    "This case changed in the meantime. Reload it.", null, "REFRESH", null);
        }
        return c;
    }

    private CaseView map(ResultSet rs, int n) throws SQLException {
        return new CaseView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getObject(5, UUID.class), rs.getString(6), rs.getString(7), rs.getString(8),
                rs.getObject(9, UUID.class), rs.getString(10), rs.getObject(11, UUID.class), rs.getString(12),
                time.local(rs.getTimestamp(13).toInstant()), time.local(rs.getTimestamp(14).toInstant()),
                rs.getString(15), rs.getObject(16, UUID.class), rs.getString(17), rs.getObject(18, UUID.class),
                rs.getString(19), rs.getObject(20, UUID.class), ts(rs.getTimestamp(21)), rs.getObject(22, UUID.class),
                ts(rs.getTimestamp(23)), ts(rs.getTimestamp(24)), time.local(rs.getTimestamp(25).toInstant()),
                rs.getInt(26));
    }

    private OffsetDateTime ts(java.sql.Timestamp t) {
        return t == null ? null : time.local(t.toInstant());
    }
}
