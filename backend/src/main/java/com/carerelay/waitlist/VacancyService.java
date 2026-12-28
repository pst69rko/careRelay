package com.carerelay.waitlist;

import com.carerelay.booking.BookingService;
import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.inbox.InboxWriter;
import com.carerelay.common.outbox.OutboxWriter;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.WaitlistStore.VacancyRow;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The review queue for openings freed by moves (F32) and the VacancyCloser worker (spec 10.2): openings whose start
 * has come close UNFILLED; reviews past their deadline go public automatically with an overdue task (A-01).
 */
@Service
public class VacancyService {
    private static final Logger log = LoggerFactory.getLogger(VacancyService.class);

    private final JdbcClient jdbc;
    private final WaitlistStore store;
    private final RecoveryCoordinator coordinator;
    private final BookingService booking;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final DecisionEventWriter audit;
    private final OutboxWriter outbox;
    private final InboxWriter inbox;
    private final TransactionTemplate tx;
    private final StaffRefillService refill;

    public VacancyService(JdbcClient jdbc, WaitlistStore store, RecoveryCoordinator coordinator,
                          BookingService booking, ClinicTime time, CareRelayProperties props,
                          DecisionEventWriter audit, OutboxWriter outbox, InboxWriter inbox, TransactionTemplate tx,
                          StaffRefillService refill) {
        this.jdbc = jdbc;
        this.store = store;
        this.coordinator = coordinator;
        this.booking = booking;
        this.time = time;
        this.props = props;
        this.audit = audit;
        this.outbox = outbox;
        this.inbox = inbox;
        this.tx = tx;
        this.refill = refill;
    }

    public record VacancyView(UUID id, String status, String cause, UUID slotId, OffsetDateTime startAt,
                              OffsetDateTime endAt, UUID doctorId, String doctorName, OffsetDateTime openedAt,
                              OffsetDateTime reviewDueAt, OffsetDateTime releasedAt, String filledChannel,
                              String sourcePatientAlias, String pendingOfferPatientAlias,
                              OffsetDateTime pendingOfferExpiresAt, int offersMade, int version, int waiting) {}

    public record VacancyList(List<VacancyView> items, OffsetDateTime serverNow) {}

    @Transactional(readOnly = true)
    public VacancyList list(Actor actor, String status) {
        String filter = status == null || status.isBlank()
                ? " AND (v.status IN ('REVIEW','RECOVERY','PUBLIC') OR (v.status = 'CLOSED_LATE' AND s.start_at > :now))"
                : " AND v.status = :status";
        var stmt = jdbc.sql("""
                SELECT v.id, v.status, v.cause, v.slot_id, s.start_at, s.end_at, d.id, d.display_name, v.opened_at,
                  v.review_due_at, v.released_at, v.filled_channel, sp.display_name, op.display_name, o.expires_at,
                  (SELECT count(*) FROM offer x WHERE x.vacancy_id = v.id), v.version
                FROM vacancy v JOIN slot s ON s.id = v.slot_id JOIN doctor d ON d.id = s.doctor_id
                LEFT JOIN appointment sa ON sa.id = v.source_visit_id LEFT JOIN patient sp ON sp.id = sa.patient_id
                LEFT JOIN offer o ON o.vacancy_id = v.id AND o.status = 'PENDING'
                LEFT JOIN patient op ON op.id = o.patient_id
                WHERE v.clinic_id = :clinic""" + filter + " ORDER BY s.start_at LIMIT 200")
                .param("clinic", actor.clinicId()).param("now", Timestamp.from(time.now()));
        if (status != null && !status.isBlank()) stmt = stmt.param("status", status);
        List<VacancyView> items = stmt.query((rs, n) -> new VacancyView(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getObject(4, UUID.class), time.local(rs.getTimestamp(5).toInstant()),
                time.local(rs.getTimestamp(6).toInstant()), rs.getObject(7, UUID.class), rs.getString(8),
                time.local(rs.getTimestamp(9).toInstant()), ts(rs.getTimestamp(10)), ts(rs.getTimestamp(11)),
                rs.getString(12), rs.getString(13), rs.getString(14), ts(rs.getTimestamp(15)), rs.getInt(16),
                rs.getInt(17), 0)).list().stream().map(this::withWaiting).toList();
        return new VacancyList(items, time.serverNow());
    }

    /** How many people staff could ask now; only worth counting while the time is still to be given away. */
    private VacancyView withWaiting(VacancyView v) {
        if (!"RECOVERY".equals(v.status())) return v;
        return new VacancyView(v.id(), v.status(), v.cause(), v.slotId(), v.startAt(), v.endAt(), v.doctorId(),
                v.doctorName(), v.openedAt(), v.reviewDueAt(), v.releasedAt(), v.filledChannel(), v.sourcePatientAlias(),
                v.pendingOfferPatientAlias(), v.pendingOfferExpiresAt(), v.offersMade(), v.version(),
                refill.waiting(v.id()));
    }

    /** Staff decision on a REVIEW opening: to the waiting list (RECOVERY) or straight to public search. */
    @Transactional(propagation = Propagation.MANDATORY)
    public VacancyView release(Actor actor, UUID vacancyId, String target) {
        VacancyRow peek = store.vacancy(vacancyId).filter(v -> v.clinicId().equals(actor.clinicId()))
                .orElseThrow(ApiException::notFound);
        booking.lockForRecovery(peek.doctorId(), null);
        VacancyRow v = store.vacancy(vacancyId).orElseThrow();
        boolean mayPublish = "RECOVERY".equals(v.status()) && "PUBLIC".equals(target) && !store.hasPendingOffer(v.id());
        if (!"REVIEW".equals(v.status()) && !mayPublish) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                    "This time is not waiting for a decision any more.");
        }
        Instant now = time.now();
        if ("WAITLIST".equals(target)) {
            jdbc.sql("UPDATE vacancy SET status = 'RECOVERY', review_due_at = NULL, version = version + 1, "
                    + "updated_at = now() WHERE id = ?").param(v.id()).update();
            booking.moveSlot(v.slotId(), Set.of("REVIEW"), "RECOVERY");
            audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), null, "VACANCY", v.id(),
                    "VACANCY_TO_WAITLIST", "REVIEW", "RECOVERY", "STAFF_REVIEW", Map.of()));
            outbox.enqueue(OutboxWriter.Job.now(actor.clinicId(), "RECOVERY_NEXT", "VACANCY", v.id(),
                    "RECOVERY_NEXT:vacancy:" + v.id() + ":release", Map.of("vacancyId", v.id().toString())));
        } else if ("PUBLIC".equals(target)) {
            coordinator.releaseToPublic(v, now, "STAFF_PUBLISH");
        } else {
            throw ApiException.invalid("target", "WAITLIST or PUBLIC");
        }
        return list(actor, null).items().stream().filter(x -> x.id().equals(vacancyId)).findFirst()
                .orElseGet(() -> list(actor, "PUBLIC").items().stream().filter(x -> x.id().equals(vacancyId))
                        .findFirst().orElse(null));
    }

    // ---- VacancyCloser worker ------------------------------------------------------------------------------

    @Scheduled(fixedDelay = 60_000, initialDelay = 15_000)
    public void tick() {
        if (props.workersEnabled()) closeDue();
    }

    /** @return number of vacancies changed */
    public int closeDue() {
        Instant now = time.now();
        List<UUID> due = jdbc.sql("""
                SELECT v.id FROM vacancy v JOIN slot s ON s.id = v.slot_id
                WHERE (v.status IN ('RECOVERY','PUBLIC','REVIEW') AND s.start_at <= :now)
                   OR (v.status = 'REVIEW' AND v.review_due_at <= :now)
                LIMIT 500""").param("now", Timestamp.from(now)).query(UUID.class).list();
        int changed = 0;
        for (UUID id : due) {
            try {
                Boolean ok = tx.execute(s -> closeOne(id));
                if (Boolean.TRUE.equals(ok)) changed++;
            } catch (RuntimeException e) {
                log.warn("VacancyCloser failed for {}: {}", id, e.toString());
            }
        }
        return changed;
    }

    private boolean closeOne(UUID id) {
        VacancyRow peek = store.vacancy(id).orElse(null);
        if (peek == null) return false;
        booking.lockForRecovery(peek.doctorId(), null);
        VacancyRow v = store.vacancy(id).orElseThrow();
        Instant now = time.now();
        if (Set.of("RECOVERY", "PUBLIC", "REVIEW").contains(v.status()) && !v.start().isAfter(now)) {
            if (store.hasPendingOffer(v.id())) return false; // its deadline is before start; the expirer runs first
            coordinator.closeUnfilled(v, now);
            return true;
        }
        if ("REVIEW".equals(v.status()) && v.reviewDueAt() != null && !v.reviewDueAt().isAfter(now)) {
            coordinator.releaseToPublic(v, now, "REVIEW_OVERDUE");
            jdbc.sql("INSERT INTO call_task (clinic_id, kind, vacancy_id, due_at, status) VALUES (?, 'REVIEW_OVERDUE', ?, ?, 'OPEN')")
                    .params(v.clinicId(), v.id(), Timestamp.from(v.reviewDueAt())).update();
            inbox.staffAlert(v.clinicId(), "REVIEW_OVERDUE:" + v.id(), "Review overdue: time published",
                    "A time freed by a move (" + time.label(v.start()) + ") was not reviewed in time, so it was "
                            + "published for anyone to book.", "/admin/vacancies");
            return true;
        }
        return false;
    }

    private OffsetDateTime ts(java.sql.Timestamp t) {
        return t == null ? null : time.local(t.toInstant());
    }
}
