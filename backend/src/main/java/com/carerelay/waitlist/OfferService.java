package com.carerelay.waitlist;

import com.carerelay.booking.BookingService;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.WaitlistStore.OfferRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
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
 * Offers from the patient's side (F29) and the staff-assisted reply (F30). Accepting calls the booking service:
 * a NEW entry books, an EARLIER entry moves the current visit, both in the same commit as the offer's acceptance.
 */
@Service
public class OfferService {
    static final Set<String> CALL_OUTCOMES =
            Set.of("REACHED_ACCEPTED", "REACHED_DECLINED", "NO_ANSWER", "LEFT_MESSAGE", "WRONG_NUMBER");

    private final WaitlistStore store;
    private final BookingService booking;
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final DecisionEventWriter audit;

    public OfferService(WaitlistStore store, BookingService booking, JdbcClient jdbc, ClinicTime time,
                        DecisionEventWriter audit) {
        this.store = store;
        this.booking = booking;
        this.jdbc = jdbc;
        this.time = time;
        this.audit = audit;
    }

    public record CurrentVisit(UUID id, OffsetDateTime startAt, OffsetDateTime endAt, String status,
                               String referenceCode) {}

    public record OfferView(UUID id, String status, String type, String channel, OffsetDateTime offeredAt,
                            OffsetDateTime expiresAt, OffsetDateTime startAt, OffsetDateTime endAt, int durationMinutes,
                            UUID doctorId, String doctorName, String location, String patientAlias,
                            CurrentVisit currentVisit, UUID resultingVisitId, int version, OffsetDateTime serverNow) {}

    private static final String SELECT = """
            SELECT o.id, o.status, w.type, o.channel, o.offered_at, o.expires_at, s.start_at, s.end_at, d.id,
              d.display_name, l.name, p.display_name, a.id, a.start_at, a.end_at, a.status, a.reference_code,
              o.resulting_visit_id, o.version
            FROM offer o JOIN wait_entry w ON w.id = o.wait_entry_id JOIN vacancy v ON v.id = o.vacancy_id
            JOIN slot s ON s.id = v.slot_id JOIN doctor d ON d.id = s.doctor_id JOIN location l ON l.id = s.location_id
            JOIN patient p ON p.id = o.patient_id LEFT JOIN appointment a ON a.id = w.original_visit_id
            """;

    @Transactional(readOnly = true)
    public List<OfferView> list(Actor actor) {
        if (!actor.isPatient()) throw ApiException.forbidden();
        return jdbc.sql(SELECT + " WHERE o.patient_id = ? ORDER BY (o.status = 'PENDING') DESC, o.offered_at DESC "
                        + "LIMIT 20").param(actor.patientId()).query(this::map).list();
    }

    @Transactional(readOnly = true)
    public OfferView get(Actor actor, UUID id) {
        var stmt = jdbc.sql(SELECT + " WHERE o.id = :id AND o.clinic_id = :clinic"
                        + (actor.isPatient() ? " AND o.patient_id = :p" : ""))
                .param("id", id).param("clinic", actor.clinicId());
        if (actor.isPatient()) stmt = stmt.param("p", actor.patientId());
        if (actor.isDoctor()) throw ApiException.notFound();
        return stmt.query(this::map).optional().orElseThrow(ApiException::notFound);
    }

    public record ReplyResult(UUID offerId, String status, UUID appointmentId, String referenceCode) {}

    /** ACCEPT or DECLINE before the hard deadline; a late reply is always 409 OFFER_EXPIRED. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ReplyResult reply(Actor actor, UUID offerId, String decision, Integer version, String callOutcome) {
        OfferRow o = store.offer(offerId).filter(x -> x.clinicId().equals(actor.clinicId()))
                .orElseThrow(ApiException::notFound);
        if (actor.isPatient() && !o.patientId().equals(actor.patientId())) throw ApiException.notFound();
        if (actor.isDoctor()) throw ApiException.forbidden();
        if (actor.isPatient() && callOutcome != null) throw ApiException.invalid("callOutcome", "staff only");
        if (callOutcome != null && !CALL_OUTCOMES.contains(callOutcome)) {
            throw ApiException.invalid("callOutcome", "unknown call outcome");
        }
        if (version != null && version != o.version()) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCode.STALE_VERSION,
                    "This offer changed in the meantime. Reload it.", null, "REFRESH", null);
        }
        Instant now = time.now();
        if (!"PENDING".equals(o.status()) || !now.isBefore(o.expiresAt())) throw closed(o, now);
        if ("ACCEPT".equals(decision)) {
            BookingService.Booked b = booking.consume(actor, o.reservationId(), null, null,
                    jdbc.sql("SELECT COALESCE(purpose, '') FROM wait_entry WHERE id = ?").param(o.entryId())
                            .query(String.class).single());
            jdbc.sql("UPDATE offer SET replied_by = ?, call_outcome = ? WHERE id = ?")
                    .params(actor.userId(), callOutcome, o.id()).update();
            return new ReplyResult(o.id(), "ACCEPTED", b.appointmentId(), b.referenceCode());
        }
        if (!"DECLINE".equals(decision)) throw ApiException.invalid("decision", "must be ACCEPT or DECLINE");
        // lock order: booking.close locks slot then reservation; the listener then marks the offer DECLINED
        if (!booking.close(o.reservationId(), "RELEASED", actor.userId(), "OFFER_DECLINED")) {
            throw closed(store.offer(o.id()).orElseThrow(), now);
        }
        jdbc.sql("UPDATE offer SET replied_by = ?, call_outcome = ? WHERE id = ?")
                .params(actor.userId(), callOutcome, o.id()).update();
        jdbc.sql("UPDATE call_task SET status = 'DONE', outcome = COALESCE(?, 'REACHED_DECLINED'), version = version + 1, "
                + "updated_at = now() WHERE offer_id = ? AND status IN ('OPEN','CANCELLED')").params(callOutcome, o.id())
                .update();
        return new ReplyResult(o.id(), "DECLINED", null, null);
    }

    /** Staff take the question back, to ask somebody else. The patient is told that the time is gone. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void takeBack(Actor actor, UUID offerId) {
        OfferRow o = store.offer(offerId).filter(x -> x.clinicId().equals(actor.clinicId()))
                .orElseThrow(ApiException::notFound);
        if (!booking.close(o.reservationId(), "REVOKED", actor.userId(), "TAKEN_BACK")) throw closed(o, time.now());
    }

    /** F38: an offer that could not be delivered is closed at once, so the next patient is asked without waiting. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deliveryFailed(UUID offerId) {
        OfferRow o = store.offer(offerId).orElse(null);
        if (o == null || !"PENDING".equals(o.status())) return;
        jdbc.sql("UPDATE offer SET status = 'DELIVERY_FAILED', version = version + 1, updated_at = now() "
                + "WHERE id = ? AND status = 'PENDING'").param(offerId).update();
        booking.close(o.reservationId(), "REVOKED", null, "DELIVERY_FAILED");
    }

    static ApiException closed(OfferRow o, Instant now) {
        boolean expired = "EXPIRED".equals(o.status()) || ("PENDING".equals(o.status()) && !now.isBefore(o.expiresAt()));
        return new ApiException(HttpStatus.CONFLICT, expired ? ErrorCode.OFFER_EXPIRED : ErrorCode.OFFER_CLOSED,
                expired ? "This offer has ended. Your current appointment is unchanged."
                        : "This offer is closed. Your current appointment is unchanged.", null, "REFRESH",
                Map.of("status", o.status()));
    }

    private OfferView map(ResultSet rs, int n) throws SQLException {
        Instant start = rs.getTimestamp(7).toInstant();
        Instant end = rs.getTimestamp(8).toInstant();
        CurrentVisit cv = rs.getObject(13) == null ? null : new CurrentVisit(rs.getObject(13, UUID.class),
                time.local(rs.getTimestamp(14).toInstant()), time.local(rs.getTimestamp(15).toInstant()),
                rs.getString(16), rs.getString(17));
        String status = rs.getString(2);
        Instant expires = rs.getTimestamp(6).toInstant();
        if ("PENDING".equals(status) && !time.now().isBefore(expires)) status = "EXPIRED";
        return new OfferView(rs.getObject(1, UUID.class), status, rs.getString(3), rs.getString(4),
                time.local(rs.getTimestamp(5).toInstant()), time.local(expires), time.local(start), time.local(end),
                (int) java.time.Duration.between(start, end).toMinutes(), rs.getObject(9, UUID.class),
                rs.getString(10), rs.getString(11), rs.getString(12), cv, rs.getObject(18, UUID.class),
                rs.getInt(19), time.serverNow());
    }
}
