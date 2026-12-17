package com.carerelay.disruption;

import com.carerelay.availability.ScheduleService;
import com.carerelay.booking.BookingService;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiError;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.inbox.InboxWriter;
import com.carerelay.common.outbox.OutboxWriter;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Doctor absence (F33, F35, F36; spec 9). An absence removes capacity, so it never creates a vacancy: free slots
 * are blocked, holds and offers revoked, booked visits become DISRUPTED and each gets exactly one OPEN case.
 * A single provider cancellation is the same thing with the interval of one slot (A-07).
 */
@Service
public class AbsenceService {
    static final Set<String> REASONS = Set.of("DOCTOR_LEAVE", "DOCTOR_SICK", "PROVIDER_CANCEL", "CLINIC_CLOSURE");

    private final JdbcClient jdbc;
    private final BookingService booking;
    private final ScheduleService schedules;
    private final ClinicTime time;
    private final DecisionEventWriter audit;
    private final OutboxWriter outbox;
    private final InboxWriter inbox;

    public AbsenceService(JdbcClient jdbc, BookingService booking, ScheduleService schedules, ClinicTime time,
                          DecisionEventWriter audit, OutboxWriter outbox, InboxWriter inbox) {
        this.jdbc = jdbc;
        this.booking = booking;
        this.schedules = schedules;
        this.time = time;
        this.audit = audit;
        this.outbox = outbox;
        this.inbox = inbox;
    }

    public record AbsenceRequest(UUID doctorId, OffsetDateTime from, OffsetDateTime to, String reasonCode) {}

    public record Preview(UUID doctorId, OffsetDateTime from, OffsetDateTime to, int freeSlots, int holds, int offers,
                          List<BookingService.AffectedVisit> visits, List<BookingService.AffectedVisit> activeSessions,
                          boolean blocked) {}

    public record Created(UUID absenceId, int blockedSlots, int revokedHolds, int revokedOffers, int casesCreated,
                          boolean replayed) {}

    public record AbsenceView(UUID id, UUID doctorId, String doctorName, OffsetDateTime from, OffsetDateTime to,
                              String reasonCode, String status, int openCases, int movedCases, int closedCases,
                              OffsetDateTime createdAt) {}

    public record Lifted(UUID absenceId, String status, int retiredSlots, int addedSlots) {}

    @Transactional(readOnly = true)
    public Preview preview(Actor actor, AbsenceRequest req) {
        authorize(actor, req.doctorId());
        validate(req);
        var impact = booking.previewAbsence(actor.clinicId(), req.doctorId(), req.from().toInstant(), req.to().toInstant());
        return new Preview(req.doctorId(), req.from(), req.to(), impact.freeSlots(), impact.holds(), impact.offers(),
                impact.visits(), impact.activeSessions(), !impact.activeSessions().isEmpty());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Created create(Actor actor, AbsenceRequest req) {
        authorize(actor, req.doctorId());
        validate(req);
        Instant from = req.from().toInstant();
        Instant to = req.to().toInstant();
        booking.lockForRecovery(req.doctorId(), null);
        // idempotent: the same doctor and interval already blocked returns the first result (T07)
        Optional<UUID> existing = jdbc.sql("""
                SELECT id FROM absence WHERE doctor_id = ? AND start_at = ? AND end_at = ? AND status = 'ACTIVE'""")
                .params(req.doctorId(), Timestamp.from(from), Timestamp.from(to)).query(UUID.class).optional();
        if (existing.isPresent()) {
            int cases = jdbc.sql("SELECT count(*) FROM disruption_case WHERE absence_id = ?").param(existing.get())
                    .query(Integer.class).single();
            return new Created(existing.get(), 0, 0, 0, cases, true);
        }
        UUID absenceId = jdbc.sql("""
                INSERT INTO absence (clinic_id, doctor_id, start_at, end_at, reason_code, created_by)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id""")
                .params(actor.clinicId(), req.doctorId(), Timestamp.from(from), Timestamp.from(to), req.reasonCode(),
                        actor.userId())
                .query(UUID.class).single();
        jdbc.sql("""
                INSERT INTO schedule_exception (clinic_id, doctor_id, kind, start_at, end_at, reason_code, absence_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)""")
                .params(actor.clinicId(), req.doctorId(), "CLINIC_CLOSURE".equals(req.reasonCode()) ? "HOLIDAY" : "LEAVE",
                        Timestamp.from(from), Timestamp.from(to), req.reasonCode(), absenceId)
                .update();
        BookingService.AbsenceImpact impact = booking.applyAbsence(actor, req.doctorId(), from, to, req.reasonCode());
        String doctor = jdbc.sql("SELECT display_name FROM doctor WHERE id = ?").param(req.doctorId())
                .query(String.class).single();
        int cases = 0;
        for (BookingService.AffectedVisit v : impact.visits()) {
            Optional<UUID> caseId = jdbc.sql("""
                    INSERT INTO disruption_case (clinic_id, absence_id, source_visit_id)
                    VALUES (?, ?, ?) ON CONFLICT (source_visit_id) DO NOTHING RETURNING id""")
                    .params(actor.clinicId(), absenceId, v.visitId()).query(UUID.class).optional();
            if (caseId.isEmpty()) continue;
            cases++;
            audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), v.patientId(), "CASE",
                    caseId.get(), "CASE_OPENED", null, "OPEN", req.reasonCode(),
                    Map.of("visitId", v.visitId().toString(), "absenceId", absenceId.toString())));
            outbox.notify(actor.clinicId(), "VISIT_DISRUPTED", "APPOINTMENT", v.visitId(),
                    "VISIT_DISRUPTED:" + v.visitId(), inbox.userOfPatient(v.patientId()),
                    "Your visit needs a new time",
                    doctor + " cannot see you on " + time.label(v.startAt().toInstant()) + ". That time is no longer "
                            + "available. The clinic will contact you to arrange another time with " + doctor + ".",
                    "/visits/" + v.visitId(), null, null);
        }
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), null, "ABSENCE", absenceId,
                "ABSENCE_CREATED", null, "ACTIVE", req.reasonCode(),
                Map.of("blockedSlots", impact.slotIds().size(), "cases", cases, "revokedHolds", impact.holds(),
                        "revokedOffers", impact.offers())));
        if (cases > 0) {
            inbox.staffAlert(actor.clinicId(), "ABSENCE:" + absenceId, cases + " visits need a new time",
                    doctor + " is absent " + time.label(from) + " to " + time.label(to) + ". " + cases
                            + " patients must be contacted.", "/admin/cases?absenceId=" + absenceId);
        }
        return new Created(absenceId, impact.slotIds().size(), impact.holds(), impact.offers(), cases, false);
    }

    /** F36: restore hours only when every case is resolved; never reinstates disrupted visits or old offers. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Lifted lift(Actor actor, UUID absenceId) {
        record Row(UUID doctorId, Instant from, Instant to, String status) {}
        Row a = jdbc.sql("SELECT doctor_id, start_at, end_at, status FROM absence WHERE id = ? AND clinic_id = ?")
                .params(absenceId, actor.clinicId())
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(),
                        rs.getTimestamp(3).toInstant(), rs.getString(4)))
                .optional().orElseThrow(ApiException::notFound);
        authorize(actor, a.doctorId());
        booking.lockForRecovery(a.doctorId(), null);
        if ("LIFTED".equals(a.status())) return new Lifted(absenceId, "LIFTED", 0, 0);
        int open = jdbc.sql("SELECT count(*) FROM disruption_case WHERE absence_id = ? AND status = 'OPEN'")
                .param(absenceId).query(Integer.class).single();
        if (open > 0) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.OPEN_CASES_REMAIN,
                    open + " affected visits are still open. Resolve every case before restoring the hours.", null,
                    null, Map.of("openCases", open));
        }
        jdbc.sql("UPDATE absence SET status = 'LIFTED', lifted_at = ?, version = version + 1, updated_at = now() WHERE id = ?")
                .params(Timestamp.from(time.now()), absenceId).update();
        jdbc.sql("UPDATE schedule_exception SET active = false, updated_at = now() WHERE absence_id = ?")
                .param(absenceId).update();
        int retired = booking.retireBlocked(actor.clinicId(), a.doctorId(), a.from(), a.to());
        int added = schedules.regenerate(actor.clinicId(), a.doctorId()).toInsert().size();
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), null, "ABSENCE", absenceId,
                "ABSENCE_LIFTED", "ACTIVE", "LIFTED", null, Map.of("retired", retired, "added", added)));
        return new Lifted(absenceId, "LIFTED", retired, added);
    }

    @Transactional(readOnly = true)
    public List<AbsenceView> list(Actor actor, UUID doctorId) {
        UUID doctor = actor.isDoctor() ? actor.doctorId() : doctorId;
        if (actor.isPatient()) throw ApiException.forbidden();
        String filter = doctor == null ? "" : " AND a.doctor_id = :doctor";
        var stmt = jdbc.sql("""
                SELECT a.id, a.doctor_id, d.display_name, a.start_at, a.end_at, a.reason_code, a.status,
                  count(c.id) FILTER (WHERE c.status = 'OPEN'),
                  count(c.id) FILTER (WHERE c.resolution = 'MOVED'),
                  count(c.id) FILTER (WHERE c.resolution = 'CANCELLED_PROVIDER'), a.created_at
                FROM absence a JOIN doctor d ON d.id = a.doctor_id LEFT JOIN disruption_case c ON c.absence_id = a.id
                WHERE a.clinic_id = :clinic""" + filter + " " + """
                 GROUP BY a.id, d.display_name ORDER BY a.start_at DESC LIMIT 100""").param("clinic", actor.clinicId());
        if (doctor != null) stmt = stmt.param("doctor", doctor);
        return stmt.query((rs, n) -> new AbsenceView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), time.local(rs.getTimestamp(4).toInstant()), time.local(rs.getTimestamp(5).toInstant()),
                rs.getString(6), rs.getString(7), rs.getInt(8), rs.getInt(9), rs.getInt(10),
                time.local(rs.getTimestamp(11).toInstant()))).list();
    }

    private void authorize(Actor actor, UUID doctorId) {
        if (doctorId == null) throw ApiException.invalid("doctorId", "choose a doctor");
        if (actor.isPatient()) throw ApiException.forbidden();
        if (actor.isDoctor() && !doctorId.equals(actor.doctorId())) throw ApiException.forbidden();
        if (jdbc.sql("SELECT count(*) FROM doctor WHERE id = ? AND clinic_id = ?").params(doctorId, actor.clinicId())
                .query(Long.class).single() == 0) throw ApiException.notFound();
    }

    private void validate(AbsenceRequest req) {
        List<ApiError.FieldError> errors = new ArrayList<>();
        if (req.from() == null) errors.add(new ApiError.FieldError("from", "required"));
        if (req.to() == null) errors.add(new ApiError.FieldError("to", "required"));
        if (req.from() != null && req.to() != null && !req.to().isAfter(req.from())) {
            errors.add(new ApiError.FieldError("to", "must be after the start"));
        }
        if (req.to() != null && !req.to().toInstant().isAfter(time.now())) {
            errors.add(new ApiError.FieldError("to", "must be in the future"));
        }
        if (req.reasonCode() == null || !REASONS.contains(req.reasonCode())) {
            errors.add(new ApiError.FieldError("reasonCode", "one of " + REASONS));
        }
        if (!errors.isEmpty()) throw ApiException.invalid(errors);
    }
}
