package com.carerelay.disruption;

import com.carerelay.booking.BookingService;
import com.carerelay.common.CareRelayProperties;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * P1 (F43, spec 9.1): automated replacement proposals. For each open case the earliest compatible time (same
 * doctor, same length, free, after the cutoff, no clash for the patient) is suggested; staff approve the batch;
 * each patient gets one expiring PROPOSAL reservation. Accepting is an ordinary booking move that resolves the case
 * in the same commit; declining never books a substitute and hands the case back to staff.
 */
@Service
public class ProposalService {
    private final JdbcClient jdbc;
    private final BookingService booking;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final OutboxWriter outbox;
    private final InboxWriter inbox;
    private final org.springframework.transaction.support.TransactionTemplate perItem;

    public ProposalService(JdbcClient jdbc, BookingService booking, ClinicTime time, CareRelayProperties props,
                           OutboxWriter outbox, InboxWriter inbox,
                           org.springframework.transaction.PlatformTransactionManager txm) {
        // each proposal commits on its own: one taken time must not undo the others
        this.perItem = new org.springframework.transaction.support.TransactionTemplate(txm);
        this.perItem.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.jdbc = jdbc;
        this.booking = booking;
        this.time = time;
        this.props = props;
        this.outbox = outbox;
        this.inbox = inbox;
    }

    public record Suggestion(UUID caseId, UUID visitId, String patientAlias, OffsetDateTime originalStartAt,
                             UUID slotId, OffsetDateTime proposedStartAt, OffsetDateTime proposedEndAt, String note) {}

    public record ProposalView(UUID id, String state, UUID caseId, OffsetDateTime expiresAt, OffsetDateTime startAt,
                               OffsetDateTime endAt, String doctorName, String location, UUID originalVisitId,
                               OffsetDateTime originalStartAt, String referenceCode, OffsetDateTime serverNow) {}

    @Transactional(readOnly = true)
    public List<Suggestion> preview(Actor actor, UUID absenceId) {
        if (!props.features().proposals()) throw ApiException.notFound();
        record Open(UUID caseId, UUID visitId, UUID patientId, String alias, UUID doctorId, Instant start, Instant end) {}
        List<Open> cases = jdbc.sql("""
                SELECT c.id, a.id, a.patient_id, p.display_name, a.doctor_id, a.start_at, a.end_at
                FROM disruption_case c JOIN appointment a ON a.id = c.source_visit_id JOIN patient p ON p.id = a.patient_id
                WHERE c.clinic_id = :clinic AND c.status = 'OPEN' AND (CAST(:absence AS uuid) IS NULL OR c.absence_id = :absence)
                  AND NOT EXISTS (SELECT 1 FROM reservation r WHERE r.case_id = c.id AND r.state = 'ACTIVE')
                ORDER BY a.start_at""")
                .param("clinic", actor.clinicId()).param("absence", absenceId)
                .query((rs, n) -> new Open(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getString(4), rs.getObject(5, UUID.class),
                        rs.getTimestamp(6).toInstant(), rs.getTimestamp(7).toInstant())).list();
        List<Object[]> taken = new ArrayList<>(); // do not suggest the same time to two patients
        List<Suggestion> out = new ArrayList<>();
        Instant earliest = time.now().plus(props.bookingCutoff());
        for (Open c : cases) {
            int minutes = (int) java.time.Duration.between(c.start(), c.end()).toMinutes();
            List<Object[]> candidates = jdbc.sql("""
                    SELECT s.id, s.start_at, s.start_at + make_interval(mins => :minutes) FROM slot s
                    WHERE s.doctor_id = :doctor AND s.status = 'AVAILABLE' AND s.start_at > :earliest
                      AND (SELECT sum(x.end_at - x.start_at) FROM slot x WHERE x.doctor_id = s.doctor_id
                        AND x.location_id = s.location_id AND x.status = 'AVAILABLE' AND x.start_at >= s.start_at
                        AND x.end_at <= s.start_at + make_interval(mins => :minutes)) = make_interval(mins => :minutes)
                      AND NOT EXISTS (SELECT 1 FROM appointment a WHERE a.patient_id = :patient
                        AND a.status IN ('BOOKED','CHECKED_IN','IN_PROGRESS') AND a.start_at < s.start_at + make_interval(mins => :minutes)
                        AND a.end_at > s.start_at)
                    ORDER BY s.start_at, s.id LIMIT 50""")
                    .param("doctor", c.doctorId()).param("earliest", Timestamp.from(earliest))
                    .param("minutes", minutes).param("patient", c.patientId())
                    .query((rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(),
                            rs.getTimestamp(3).toInstant()}).list();
            Object[] pick = candidates.stream().filter(x -> taken.stream().noneMatch(y -> y[3].equals(c.doctorId())
                    && ((Instant) x[1]).isBefore((Instant) y[2]) && ((Instant) y[1]).isBefore((Instant) x[2])))
                    .findFirst().orElse(null);
            if (pick == null) {
                out.add(new Suggestion(c.caseId(), c.visitId(), c.alias(), time.local(c.start()), null, null, null,
                        "No compatible time; contact the patient"));
            } else {
                taken.add(new Object[] {pick[0], pick[1], pick[2], c.doctorId()});
                out.add(new Suggestion(c.caseId(), c.visitId(), c.alias(), time.local(c.start()), (UUID) pick[0],
                        time.local((Instant) pick[1]), time.local((Instant) pick[2]), null));
            }
        }
        return out;
    }

    public record SendItem(UUID caseId, UUID slotId) {}

    public record SendResult(UUID caseId, UUID proposalId, String error) {}

    /** Staff approve the batch. Each item is independent: one failure (time taken meanwhile) does not stop others. */
    public List<SendResult> send(Actor actor, List<SendItem> items) {
        if (!props.features().proposals()) throw ApiException.notFound();
        List<SendResult> out = new ArrayList<>();
        for (SendItem item : items) {
            UUID visitId = jdbc.sql("SELECT source_visit_id FROM disruption_case WHERE id = ? AND clinic_id = ? AND status = 'OPEN'")
                    .params(item.caseId(), actor.clinicId()).query(UUID.class).optional().orElse(null);
            if (visitId == null) {
                out.add(new SendResult(item.caseId(), null, "CASE_NOT_OPEN"));
                continue;
            }
            try {
                UUID id = perItem.execute(st -> sendOne(actor, item, visitId));
                out.add(new SendResult(item.caseId(), id, null));
            } catch (ApiException e) {
                out.add(new SendResult(item.caseId(), null, e.code().name()));
            }
        }
        return out;
    }

    private UUID sendOne(Actor actor, SendItem item, UUID visitId) {
                UUID id = booking.reserveProposal(actor, item.caseId(), visitId, item.slotId());
                jdbc.sql("UPDATE disruption_case SET next_action = 'AWAITING_PROPOSAL_REPLY', contact_status = "
                        + "CASE WHEN contact_status = 'NOT_CONTACTED' THEN 'ATTEMPTED' ELSE contact_status END, "
                        + "version = version + 1, updated_at = now() WHERE id = ?").param(item.caseId()).update();
                record Info(UUID patient, String doctor, Instant start, Instant expires) {}
                Info info = jdbc.sql("""
                        SELECT r.patient_id, d.display_name, s.start_at, r.expires_at FROM reservation r
                        JOIN slot s ON s.id = r.slot_id JOIN doctor d ON d.id = s.doctor_id WHERE r.id = ?""").param(id)
                        .query((rs, n) -> new Info(rs.getObject(1, UUID.class), rs.getString(2),
                                rs.getTimestamp(3).toInstant(), rs.getTimestamp(4).toInstant())).single();
                outbox.notify(actor.clinicId(), "PROPOSAL_CREATED", "RESERVATION", id, "PROPOSAL_CREATED:" + id,
                        inbox.userOfPatient(info.patient()), "A new time for your visit",
                        "We are holding " + time.label(info.start()) + " with " + info.doctor()
                                + " for you. Reply by " + time.label(info.expires()) + ".",
                        "/inbox/proposals/" + id, null, null);
                return id;
    }

    private static final String SELECT = """
            SELECT r.id, r.state, r.case_id, r.expires_at, s.start_at, s.end_at, d.display_name, l.name, a.id,
              a.start_at, a.reference_code
            FROM reservation r JOIN slot s ON s.id = r.slot_id JOIN doctor d ON d.id = s.doctor_id
            JOIN location l ON l.id = s.location_id JOIN appointment a ON a.id = r.prior_visit_id
            WHERE r.kind = 'PROPOSAL'""";

    @Transactional(readOnly = true)
    public List<ProposalView> mine(Actor actor) {
        if (!actor.isPatient()) throw ApiException.forbidden();
        return jdbc.sql(SELECT + " AND r.patient_id = ? ORDER BY r.created_at DESC LIMIT 20").param(actor.patientId())
                .query((rs, n) -> map(rs)).list();
    }

    @Transactional(readOnly = true)
    public ProposalView get(Actor actor, UUID id) {
        var stmt = jdbc.sql(SELECT + " AND r.id = :id AND r.clinic_id = :clinic"
                + (actor.isPatient() ? " AND r.patient_id = :p" : "")).param("id", id).param("clinic", actor.clinicId());
        if (actor.isPatient()) stmt = stmt.param("p", actor.patientId());
        return stmt.query((rs, n) -> map(rs)).optional().orElseThrow(ApiException::notFound);
    }

    public record Reply(UUID proposalId, String state, UUID appointmentId, String referenceCode) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Reply reply(Actor actor, UUID id, String decision) {
        ProposalView p = get(actor, id);
        if (!"ACTIVE".equals(p.state()) || !time.now().isBefore(p.expiresAt().toInstant())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.OFFER_EXPIRED,
                    "This proposal has ended. The clinic will contact you.", null, "REFRESH", null);
        }
        if ("ACCEPT".equals(decision)) {
            var b = booking.consume(actor, id, "PROPOSAL", "CASE_MOVE");
            return new Reply(id, "CONSUMED", b.appointmentId(), b.referenceCode());
        }
        if (!"DECLINE".equals(decision)) throw ApiException.invalid("decision", "ACCEPT or DECLINE");
        booking.close(id, "RELEASED", actor.userId(), "PROPOSAL_DECLINED");
        return new Reply(id, "RELEASED", null, null);
    }

    private ProposalView map(java.sql.ResultSet rs) throws java.sql.SQLException {
        String state = rs.getString(2);
        Instant exp = rs.getTimestamp(4).toInstant();
        if ("ACTIVE".equals(state) && !time.now().isBefore(exp)) state = "EXPIRED";
        return new ProposalView(rs.getObject(1, UUID.class), state, rs.getObject(3, UUID.class), time.local(exp),
                time.local(rs.getTimestamp(5).toInstant()), time.local(rs.getTimestamp(6).toInstant()), rs.getString(7),
                rs.getString(8), rs.getObject(9, UUID.class), time.local(rs.getTimestamp(10).toInstant()),
                rs.getString(11), time.serverNow());
    }
}
