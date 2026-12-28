package com.carerelay.walkin;

import com.carerelay.booking.BookingService;
import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.identity.AccountService;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * P1 (F44, spec 4.7): a separate, ordered walk-in queue. Serving a walk-in means picking a future free slot and
 * running the normal hold and confirm for that patient, so a walk-in can never create overlapping capacity or
 * displace a booked patient. If someone else holds the slot first, the walk-in simply stays queued (T09).
 * The queue order is arrival time: it is never a clinical priority.
 */
@Service
public class WalkInService {
    private final JdbcClient jdbc;
    private final BookingService booking;
    private final AccountService accounts;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final DecisionEventWriter audit;

    public WalkInService(JdbcClient jdbc, BookingService booking, AccountService accounts, ClinicTime time,
                         CareRelayProperties props, DecisionEventWriter audit) {
        this.jdbc = jdbc;
        this.booking = booking;
        this.accounts = accounts;
        this.time = time;
        this.props = props;
        this.audit = audit;
    }

    public record WalkInView(UUID id, int position, UUID patientId, String patientAlias, UUID doctorId,
                             String doctorName, String note, String status, OffsetDateTime arrivedAt,
                             UUID assignedVisitId, OffsetDateTime assignedStartAt, int version) {}

    public record Queue(List<WalkInView> items, OffsetDateTime serverNow) {}

    @Transactional(readOnly = true)
    public Queue list(Actor actor) {
        enabled();
        List<WalkInView> items = jdbc.sql("""
                SELECT w.id, CAST(CASE WHEN w.status = 'WAITING' THEN row_number() OVER (PARTITION BY w.status
                  ORDER BY w.arrived_at, w.id) ELSE 0 END AS int), w.patient_id, p.display_name, w.doctor_id, d.display_name,
                  w.note, w.status, w.arrived_at, w.assigned_visit_id, a.start_at, w.version
                FROM walk_in w JOIN patient p ON p.id = w.patient_id LEFT JOIN doctor d ON d.id = w.doctor_id
                LEFT JOIN appointment a ON a.id = w.assigned_visit_id
                WHERE w.clinic_id = ? AND (w.status = 'WAITING' OR w.arrived_at >= ?)
                ORDER BY (w.status = 'WAITING') DESC, w.arrived_at, w.id""")
                .params(actor.clinicId(), Timestamp.from(time.startOfDay(time.today())))
                .query((rs, n) -> new WalkInView(rs.getObject(1, UUID.class), rs.getInt(2), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getObject(5, UUID.class), rs.getString(6), rs.getString(7), rs.getString(8),
                        time.local(rs.getTimestamp(9).toInstant()), rs.getObject(10, UUID.class),
                        rs.getTimestamp(11) == null ? null : time.local(rs.getTimestamp(11).toInstant()), rs.getInt(12)))
                .list();
        return new Queue(items, time.serverNow());
    }

    /** Adds an arrival: a known patient by id, or an alias (an unknown alias gets a new patient record). */
    @Transactional(propagation = Propagation.MANDATORY)
    public WalkInView add(Actor actor, String alias, UUID knownPatient, UUID doctorId, String note) {
        enabled();
        UUID patientId = knownPatient != null ? inClinic(actor, knownPatient) : byAlias(actor, alias);
        UUID id;
        try {
            id = jdbc.sql("""
                    INSERT INTO walk_in (clinic_id, patient_id, doctor_id, note, arrived_at, created_by)
                    VALUES (?, ?, ?, ?, ?, ?) RETURNING id""")
                    .params(actor.clinicId(), patientId, doctorId, note, Timestamp.from(time.now()), actor.userId())
                    .query(UUID.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.NAME_TAKEN, "This patient is already in the queue.");
        }
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), patientId, "WALK_IN", id,
                "WALK_IN_ARRIVED", null, "WAITING", null, Map.of()));
        return find(actor, id);
    }

    /** Hold + confirm in one transaction; any failure (slot taken, clash) leaves the walk-in WAITING. */
    @Transactional(propagation = Propagation.MANDATORY)
    public WalkInView assign(Actor actor, UUID id, UUID slotId) {
        enabled();
        WalkInView w = find(actor, id);
        if (!"WAITING".equals(w.status())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION, "This walk-in is not waiting.");
        }
        var hold = booking.hold(actor, new BookingService.HoldRequest(slotId, null, w.patientId(), null));
        var booked = booking.consume(actor, hold.holdId(), "WALK_IN", "WALK_IN", w.note());
        jdbc.sql("""
                UPDATE walk_in SET status = 'ASSIGNED', assigned_visit_id = ?, closed_at = ?, version = version + 1,
                  updated_at = now() WHERE id = ? AND status = 'WAITING'""")
                .params(booked.appointmentId(), Timestamp.from(time.now()), id).update();
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), w.patientId(), "WALK_IN", id,
                "WALK_IN_ASSIGNED", "WAITING", "ASSIGNED", null, Map.of("visitId", booked.appointmentId().toString())));
        return find(actor, id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public WalkInView leave(Actor actor, UUID id) {
        enabled();
        WalkInView w = find(actor, id);
        jdbc.sql("UPDATE walk_in SET status = 'LEFT', closed_at = ?, version = version + 1, updated_at = now() "
                + "WHERE id = ? AND status = 'WAITING'").params(Timestamp.from(time.now()), id).update();
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), w.patientId(), "WALK_IN", id,
                "WALK_IN_LEFT", w.status(), "LEFT", null, Map.of()));
        return find(actor, id);
    }

    private WalkInView find(Actor actor, UUID id) {
        return list(actor).items().stream().filter(x -> x.id().equals(id)).findFirst()
                .orElseThrow(ApiException::notFound);
    }

    private UUID inClinic(Actor actor, UUID patientId) {
        return jdbc.sql("SELECT id FROM patient WHERE id = ? AND clinic_id = ?").params(patientId, actor.clinicId())
                .query(UUID.class).optional().orElseThrow(ApiException::notFound);
    }

    private UUID byAlias(Actor actor, String alias) {
        if (alias == null || !alias.matches("[A-Za-z0-9_-]{3,32}")) {
            throw ApiException.invalid("alias", "use 3 to 32 letters, digits, - or _");
        }
        return jdbc.sql("SELECT id FROM patient WHERE clinic_id = ? AND lower(alias) = lower(?)")
                .params(actor.clinicId(), alias).query(UUID.class).optional()
                .orElseGet(() -> accounts.addPatient(actor.clinicId(), alias,
                        new AccountService.Contact(null, null, false, actor.userId())).patientId());
    }

    private void enabled() {
        if (!props.features().walkins()) throw ApiException.notFound();
    }
}
