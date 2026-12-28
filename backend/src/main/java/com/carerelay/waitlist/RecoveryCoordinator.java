package com.carerelay.waitlist;

import com.carerelay.booking.BookingService;
import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.outbox.OutboxWriter;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.WaitlistStore.VacancyRow;
import com.carerelay.waitlist.engine.Exclusion;
import com.carerelay.waitlist.engine.Model.Channel;
import com.carerelay.waitlist.engine.Model.EntryType;
import com.carerelay.waitlist.engine.Model.OfferHistory;
import com.carerelay.waitlist.engine.Model.PatientState;
import com.carerelay.waitlist.engine.Model.WaitEntry;
import com.carerelay.waitlist.engine.NextStep;
import com.carerelay.waitlist.engine.RecoveryEngine;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Performs the side effects of the engine's decision (spec 8.4) in one transaction: lock, re-read, decide,
 * then either create the PENDING offer together with its exclusive reservation (slot OFFERED) and the delivery job,
 * or release the vacancy to public search, or close it.
 *
 * <p>In STAFF mode the choice is the administrator's ({@link StaffRefillService}). Runs only from RECOVERY_NEXT jobs (on vacancy creation and once per closed offer), never while an offer is
 * PENDING. The doctor row lock serializes it with every booking for that doctor.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class RecoveryCoordinator {
    private static final Logger log = LoggerFactory.getLogger(RecoveryCoordinator.class);

    private final WaitlistStore store;
    private final RecoveryEngine engine;
    private final BookingService booking;
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final DecisionEventWriter audit;
    private final OutboxWriter outbox;
    private final CareRelayProperties props;

    public RecoveryCoordinator(WaitlistStore store, RecoveryEngine engine, BookingService booking, JdbcClient jdbc,
                               ClinicTime time, DecisionEventWriter audit, OutboxWriter outbox,
                               CareRelayProperties props) {
        this.store = store;
        this.engine = engine;
        this.booking = booking;
        this.jdbc = jdbc;
        this.time = time;
        this.audit = audit;
        this.outbox = outbox;
        this.props = props;
    }

    /** Result for logs and tests. */
    public sealed interface Outcome {
        record Offered(UUID offerId, UUID patientId, Instant expiresAt) implements Outcome {}
        record Released() implements Outcome {}
        record Waiting() implements Outcome {}
        record Closed() implements Outcome {}
        record NothingToDo(String why) implements Outcome {}
    }

    public Outcome runNext(UUID vacancyId) {
        Optional<VacancyRow> peek = store.vacancy(vacancyId);
        if (peek.isEmpty()) return new Outcome.NothingToDo("no vacancy");
        booking.lockForRecovery(peek.get().doctorId(), null);
        VacancyRow v = store.vacancy(vacancyId).orElseThrow();
        if (!"RECOVERY".equals(v.status())) return new Outcome.NothingToDo("vacancy is " + v.status());
        if (!store.clinicActive(v.clinicId())) return new Outcome.NothingToDo("the clinic is suspended");
        if (store.hasPendingOffer(v.id())) return new Outcome.NothingToDo("an offer is pending");
        if (props.recoveryMode() == CareRelayProperties.RecoveryMode.STAFF) return keepForStaff(v);

        Set<UUID> excludedUnderLock = new HashSet<>();
        for (int round = 0; round < 50; round++) {
            Instant now = time.now();
            List<WaitEntry> entries = store.activeEntries(v.clinicId(), v.doctorId()).stream()
                    .filter(e -> !excludedUnderLock.contains(e.id())).toList();
            Map<UUID, PatientState> states = store.patientStates(entries.stream().map(WaitEntry::patientId).toList());
            var history = store.history(v.id());
            List<WaitEntry> ranked = engine.rankEligible(entries, v.snapshot(), states, history);
            NextStep step = engine.nextStep(now, v.snapshot(), ranked);
            switch (step) {
                case NextStep.MakeOffer m -> {
                    booking.lockForRecovery(v.doctorId(), m.entry().patientId());
                    PatientState fresh = store.patientState(m.entry().patientId());
                    Optional<Exclusion> again = engine.exclusionFor(m.entry(), v.snapshot(), fresh, history);
                    if (again.isPresent()) {
                        // checks 8-11 changed between the snapshot and the lock: pass over and decide again
                        logSkip(v.id(), m.entry().id(), again.get().name(), now);
                        excludedUnderLock.add(m.entry().id());
                        continue;
                    }
                    m.skipped().forEach(s -> logSkip(v.id(), s.id(), "TOO_LITTLE_TIME", now));
                    return offer(v, m, now);
                }
                case NextStep.ReleaseToPublic r -> {
                    r.skipped().forEach(s -> logSkip(v.id(), s.id(), "TOO_LITTLE_TIME", now));
                    releaseToPublic(v, now, "NO_ELIGIBLE_CANDIDATE");
                    return new Outcome.Released();
                }
                case NextStep.WaitUntil w -> {
                    outbox.enqueue(new OutboxWriter.Job(v.clinicId(), "RECOVERY_NEXT", "VACANCY", v.id(), 1,
                            "RECOVERY_NEXT:quiet:" + v.id() + ":" + w.at(), Map.of("vacancyId", v.id().toString()), w.at()));
                    return new Outcome.Waiting();
                }
                case NextStep.AwaitStartThenUnfilled a -> {
                    return new Outcome.Waiting();
                }
                case NextStep.CloseUnfilled c -> {
                    closeUnfilled(v, now);
                    return new Outcome.Closed();
                }
            }
        }
        log.warn("Recovery for vacancy {} gave up after 50 rounds", vacancyId);
        return new Outcome.NothingToDo("too many rounds");
    }

    /**
     * STAFF mode: the time stays off public search while the administrator can still ask somebody, and goes public as
     * soon as nobody is left to ask. A question that was not answered may be asked again, so only a "no" counts.
     */
    private Outcome keepForStaff(VacancyRow v) {
        Instant now = time.now();
        if (!now.isBefore(v.start())) {
            closeUnfilled(v, now);
            return new Outcome.Closed();
        }
        var no = new OfferHistory(Set.copyOf(jdbc.sql("SELECT patient_id FROM offer WHERE vacancy_id = ? "
                + "AND status = 'DECLINED'").param(v.id()).query(UUID.class).list()));
        boolean somebody = store.activeEntries(v.clinicId(), v.doctorId()).stream().anyMatch(e -> engine
                .exclusionForStaff(e, v.snapshot(), store.patientState(e.patientId()), no).isEmpty());
        if (somebody) return new Outcome.Waiting();
        releaseToPublic(v, now, "NOBODY_WAITING");
        return new Outcome.Released();
    }

    /** Staff want to fill a time that already went public or waits for review: off the search again first. */
    void takeBack(VacancyRow v) {
        if ("RECOVERY".equals(v.status())) return;
        if (!booking.moveSlot(v.slotId(), Set.of("AVAILABLE", "REVIEW"), "RECOVERY")) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.SLOT_TAKEN, "Somebody just took this time.", null,
                    "REFRESH", null);
        }
        jdbc.sql("UPDATE vacancy SET status = 'RECOVERY', released_at = NULL, review_due_at = NULL, "
                + "version = version + 1, updated_at = now() WHERE id = ?").param(v.id()).update();
    }

    private Outcome offer(VacancyRow v, NextStep.MakeOffer m, Instant now) {
        return offer(v, m.entry(), m.channel(), m.expiresAt(), now, null, m.skipped().size());
    }

    /** @param askedBy the administrator who chose this person, or null when the engine did */
    Outcome.Offered offer(VacancyRow v, WaitEntry e, Channel channel, Instant expiresAt, Instant now, UUID askedBy,
                          int skipped) {
        UUID prior = e.type() == EntryType.EARLIER ? e.original().id() : null;
        UUID reservation = booking.reserveForOffer(v.clinicId(), v.slotId(), e.patientId(), prior, expiresAt);
        UUID offerId = jdbc.sql("""
                INSERT INTO offer (clinic_id, vacancy_id, wait_entry_id, patient_id, reservation_id, channel,
                  offered_at, expires_at, offered_local_date, asked_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                .params(v.clinicId(), v.id(), e.id(), e.patientId(), reservation, channel.name(),
                        Timestamp.from(now), Timestamp.from(expiresAt), time.date(now), askedBy)
                .query(UUID.class).single();
        audit.write(new DecisionEventWriter.Event(v.clinicId(), askedBy, e.patientId(), "OFFER", offerId,
                "OFFER_CREATED", null, "PENDING", null,
                Map.of("vacancyId", v.id().toString(), "entryId", e.id().toString(), "channel", channel.name(),
                        "expiresAt", expiresAt.toString(), "skipped", skipped)));
        audit.write(new DecisionEventWriter.Event(v.clinicId(), askedBy, null, "VACANCY", v.id(), "OFFER_MADE",
                "RECOVERY", "RECOVERY", null, Map.of("offerId", offerId.toString())));
        outbox.enqueue(OutboxWriter.Job.now(v.clinicId(), "OFFER_CREATED", "OFFER", offerId,
                "OFFER_CREATED:" + offerId + ":1", Map.of("offerId", offerId.toString())));
        return new Outcome.Offered(offerId, e.patientId(), expiresAt);
    }

    void releaseToPublic(VacancyRow v, Instant now, String reason) {
        jdbc.sql("""
                UPDATE vacancy SET status = 'PUBLIC', released_at = ?, version = version + 1, updated_at = now()
                WHERE id = ? AND status IN ('RECOVERY','REVIEW')""").params(Timestamp.from(now), v.id()).update();
        booking.moveSlot(v.slotId(), Set.of("RECOVERY", "REVIEW"), "AVAILABLE");
        audit.write(new DecisionEventWriter.Event(v.clinicId(), null, null, "VACANCY", v.id(), "VACANCY_RELEASED",
                v.status(), "PUBLIC", reason, Map.of()));
    }

    void closeUnfilled(VacancyRow v, Instant now) {
        jdbc.sql("""
                UPDATE vacancy SET status = 'UNFILLED', closed_at = ?, version = version + 1, updated_at = now()
                WHERE id = ? AND status IN ('RECOVERY','REVIEW','PUBLIC')""").params(Timestamp.from(now), v.id())
                .update();
        booking.moveSlot(v.slotId(), Set.of("RECOVERY", "REVIEW"), "AVAILABLE");
        audit.write(new DecisionEventWriter.Event(v.clinicId(), null, null, "VACANCY", v.id(), "VACANCY_UNFILLED",
                v.status(), "UNFILLED", "START_REACHED", Map.of()));
    }

    private void logSkip(UUID vacancyId, UUID entryId, String reason, Instant now) {
        jdbc.sql("INSERT INTO offer_skip (vacancy_id, wait_entry_id, reason, evaluated_at) VALUES (?, ?, ?, ?)")
                .params(vacancyId, entryId, reason, Timestamp.from(now)).update();
    }
}
