package com.carerelay.waitlist;

import com.carerelay.availability.CapacityAdded;
import com.carerelay.booking.BookingService;
import com.carerelay.booking.ReservationClosed;
import com.carerelay.booking.SlotsBlocked;
import com.carerelay.booking.VisitBooked;
import com.carerelay.booking.VisitCancelled;
import com.carerelay.booking.VisitMoved;
import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.inbox.InboxWriter;
import com.carerelay.common.outbox.OutboxWriter;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.WaitlistStore.OfferRow;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Observer: reacts to booking domain events <b>inside the same transaction</b> (plain {@code @EventListener}), so
 * a cancellation and its vacancy, or a booking and its vacancy attribution, commit together or not at all. The
 * booking module publishes the events and knows nothing about the waitlist (no dependency cycle).
 */
@Component
class RecoveryListeners {
    private final JdbcClient jdbc;
    private final WaitlistStore store;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final DecisionEventWriter audit;
    private final OutboxWriter outbox;
    private final InboxWriter inbox;
    private final BookingService booking;

    RecoveryListeners(JdbcClient jdbc, WaitlistStore store, ClinicTime time, CareRelayProperties props,
                      DecisionEventWriter audit, OutboxWriter outbox, InboxWriter inbox, BookingService booking) {
        this.jdbc = jdbc;
        this.store = store;
        this.time = time;
        this.props = props;
        this.audit = audit;
        this.outbox = outbox;
        this.inbox = inbox;
        this.booking = booking;
    }

    /** F19: exactly one vacancy per cancelled visit (unique source_visit_id); late ones only alert staff. */
    @EventListener
    void on(VisitCancelled e) {
        Instant now = time.now();
        fulfilEarlierEntries(e.visitId(), now, "ORIGINAL_CANCELLED");
        if (e.freed() == VisitCancelled.Freed.NONE) return;
        boolean late = e.freed() == VisitCancelled.Freed.LATE;
        String status = late ? "CLOSED_LATE" : "RECOVERY";
        Optional<UUID> id = jdbc.sql("""
                INSERT INTO vacancy (clinic_id, slot_id, source_visit_id, cause, status, opened_at, closed_at)
                VALUES (?, ?, ?, 'PATIENT_CANCEL', ?, ?, ?) ON CONFLICT (source_visit_id) DO NOTHING RETURNING id""")
                .params(e.clinicId(), e.slotId(), e.visitId(), status, Timestamp.from(now),
                        late ? Timestamp.from(now) : null)
                .query(UUID.class).optional();
        if (id.isEmpty()) return;
        audit.write(new DecisionEventWriter.Event(e.clinicId(), e.actorId(), null, "VACANCY", id.get(),
                "VACANCY_OPENED", null, status, "PATIENT_CANCEL", Map.of("slotId", e.slotId().toString())));
        if (late) {
            jdbc.sql("""
                    INSERT INTO call_task (clinic_id, kind, vacancy_id, patient_id, due_at)
                    VALUES (?, 'LATE_CANCEL_ALERT', ?, ?, ?)""")
                    .params(e.clinicId(), id.get(), e.patientId(), Timestamp.from(e.start())).update();
            inbox.staffAlert(e.clinicId(), "LATE_CANCEL:" + id.get(), "Late cancellation",
                    "A visit at " + time.label(e.start()) + " was cancelled 20 minutes or less before it starts. "
                            + "Patients cannot book it any more, but you can still give it to a walk-in.", "/admin/vacancies");
        } else {
            outbox.enqueue(OutboxWriter.Job.now(e.clinicId(), "RECOVERY_NEXT", "VACANCY", id.get(),
                    "RECOVERY_NEXT:vacancy:" + id.get() + ":open", Map.of("vacancyId", id.get().toString())));
        }
    }

    /** Attribution (F39) and waitlist fulfilment (A-20) when any visit is booked. */
    @EventListener
    void on(VisitBooked e) {
        Instant now = time.now();
        String channel = "OFFER".equals(e.reservationKind()) ? "WAITLIST" : e.staffAssisted() ? "STAFF" : "PUBLIC";
        jdbc.sql("""
                UPDATE vacancy SET status = 'FILLED', filled_visit_id = ?, filled_channel = ?, closed_at = ?,
                  version = version + 1, updated_at = now()
                WHERE slot_id IN (SELECT id FROM slot WHERE id = ? OR joined_into = ?) AND status IN ('RECOVERY','PUBLIC')""")
                .params(e.visitId(), channel, Timestamp.from(now), e.slotId(), e.slotId()).update();
        if ("OFFER".equals(e.reservationKind())) {
            store.offerByReservation(e.reservationId()).ifPresent(o -> {
                jdbc.sql("""
                        UPDATE offer SET status = 'ACCEPTED', resulting_visit_id = ?, replied_at = ?,
                          replied_by = COALESCE(replied_by, ?), version = version + 1, updated_at = now()
                        WHERE id = ? AND status = 'PENDING'""")
                        .params(e.visitId(), Timestamp.from(now), e.actorId(), o.id()).update();
                jdbc.sql("UPDATE wait_entry SET status = 'FULFILLED', closed_at = ?, version = version + 1, "
                        + "updated_at = now() WHERE id = ? AND status = 'ACTIVE'").params(Timestamp.from(now),
                        o.entryId()).update();
                jdbc.sql("UPDATE call_task SET status = 'DONE', outcome = COALESCE(outcome, 'REACHED_ACCEPTED'), "
                        + "version = version + 1, updated_at = now() WHERE offer_id = ? AND status = 'OPEN'")
                        .param(o.id()).update();
                audit.write(new DecisionEventWriter.Event(e.clinicId(), e.actorId(), e.patientId(), "OFFER", o.id(),
                        "OFFER_ACCEPTED", "PENDING", "ACCEPTED", null, Map.of("visitId", e.visitId().toString())));
            });
        }
        // A-20: a NEW entry is fulfilled by any booked visit with that doctor inside its date range
        jdbc.sql("""
                UPDATE wait_entry SET status = 'FULFILLED', closed_at = ?, version = version + 1, updated_at = now()
                WHERE patient_id = ? AND doctor_id = ? AND type = 'NEW' AND status = 'ACTIVE'
                  AND range_from <= ? AND range_to >= ?""")
                .params(Timestamp.from(now), e.patientId(), e.doctorId(), time.date(e.start()), time.date(e.start()))
                .update();
    }

    /** A patient move frees the old time for staff review (A-01), never straight into automatic offers. */
    @EventListener
    void on(VisitMoved e) {
        Instant now = time.now();
        fulfilEarlierEntries(e.oldVisitId(), now, "MOVED");
        if (e.caseId() != null) return; // disruption moves: the old slot stays BLOCKED
        UUID source = jdbc.sql("SELECT id FROM vacancy WHERE filled_visit_id = ?").param(e.newVisitId())
                .query(UUID.class).optional().orElse(null);
        Instant byDeadline = now.plus(props.reviewDeadline());
        Instant cutoff = e.oldStart().minus(props.bookingCutoff());
        Instant due = cutoff.isBefore(byDeadline) ? cutoff : byDeadline;
        Optional<UUID> id = jdbc.sql("""
                INSERT INTO vacancy (clinic_id, slot_id, source_visit_id, source_vacancy_id, cause, status,
                  review_due_at, opened_at)
                VALUES (?, ?, ?, ?, 'MOVE_RELEASE', 'REVIEW', ?, ?) ON CONFLICT (source_visit_id) DO NOTHING
                RETURNING id""")
                .params(e.clinicId(), e.oldSlotId(), e.oldVisitId(), source, Timestamp.from(due), Timestamp.from(now))
                .query(UUID.class).optional();
        id.ifPresent(v -> audit.write(new DecisionEventWriter.Event(e.clinicId(), e.actorId(), null, "VACANCY", v,
                "VACANCY_OPENED", null, "REVIEW", "MOVE_RELEASE",
                Map.of("reviewDueAt", due.toString(), "slotId", e.oldSlotId().toString()))));
        if (id.isPresent() && props.recoveryMode() == CareRelayProperties.RecoveryMode.STAFF) {
            // the review is the same question as for a cancelled time: who should get it
            jdbc.sql("UPDATE vacancy SET status = 'RECOVERY', review_due_at = NULL WHERE id = ?").param(id.get()).update();
            booking.moveSlot(e.oldSlotId(), Set.of("REVIEW"), "RECOVERY");
            outbox.enqueue(OutboxWriter.Job.now(e.clinicId(), "RECOVERY_NEXT", "VACANCY", id.get(),
                    "RECOVERY_NEXT:vacancy:" + id.get() + ":open", Map.of("vacancyId", id.get().toString())));
        }
    }

    /** A closed OFFER reservation closes its offer and asks the engine for the next candidate (once per offer). */
    @EventListener
    void on(ReservationClosed e) {
        if (!"OFFER".equals(e.kind())) return;
        Optional<OfferRow> found = store.offerByReservation(e.reservationId());
        if (found.isEmpty()) return;
        OfferRow o = found.get();
        Instant now = time.now();
        String offerStatus = switch (e.state()) {
            case "EXPIRED" -> "EXPIRED";
            case "RELEASED" -> "DECLINED";
            default -> "REVOKED";
        };
        int changed = jdbc.sql("""
                UPDATE offer SET status = ?, replied_at = CASE WHEN ? = 'DECLINED' THEN ? ELSE replied_at END,
                  version = version + 1, updated_at = now() WHERE id = ? AND status = 'PENDING'""")
                .params(offerStatus, offerStatus, Timestamp.from(now), o.id()).update();
        if (changed == 1) {
            audit.write(new DecisionEventWriter.Event(e.clinicId(), null, e.patientId(), "OFFER", o.id(),
                    "OFFER_" + offerStatus, "PENDING", offerStatus, null, Map.of()));
        }
        // call task: an offer that expired before anyone recorded an attempt is a service failure (protect access)
        jdbc.sql("""
                UPDATE call_task SET status = CASE WHEN ? = 'EXPIRED' THEN 'EXPIRED' ELSE 'CANCELLED' END,
                  version = version + 1, updated_at = now() WHERE offer_id = ? AND status = 'OPEN'""")
                .params(e.state(), o.id()).update();
        if (!"ACCEPTED".equals(offerStatus)) {
            String status = jdbc.sql("SELECT status FROM offer WHERE id = ?").param(o.id()).query(String.class).single();
            if ("EXPIRED".equals(status) || "REVOKED".equals(status)) {
                outbox.notify(e.clinicId(), "OFFER_CLOSED", "OFFER", o.id(), "OFFER_CLOSED:" + o.id(),
                        inbox.userOfPatient(e.patientId()), "Offer ended",
                        "EXPIRED".equals(status)
                                ? "The time we offered you has been passed on because the reply time ended. Your "
                                        + "place on the waiting list and any current booking are unchanged."
                                : "The time we offered you is no longer available. Your place on the waiting list "
                                        + "and any current booking are unchanged.",
                        "/inbox/offers/" + o.id(), null, null);
            }
        }
        outbox.enqueue(OutboxWriter.Job.now(e.clinicId(), "RECOVERY_NEXT", "VACANCY", o.vacancyId(),
                "RECOVERY_NEXT:" + o.id(), Map.of("vacancyId", o.vacancyId().toString(), "offerId", o.id().toString())));
    }

    /** Absence: open vacancies on blocked slots are revoked; blocked time is never offered (T07). */
    @EventListener
    void on(SlotsBlocked e) {
        if (e.slotIds().isEmpty()) return;
        List<UUID> revoked = jdbc.sql("""
                UPDATE vacancy SET status = 'REVOKED', closed_at = :now, version = version + 1, updated_at = now()
                WHERE slot_id IN (:slots) AND status IN ('RECOVERY','REVIEW','PUBLIC') RETURNING id""")
                .param("now", Timestamp.from(time.now())).param("slots", e.slotIds()).query(UUID.class).list();
        for (UUID v : revoked) {
            audit.write(new DecisionEventWriter.Event(e.clinicId(), null, null, "VACANCY", v, "VACANCY_REVOKED",
                    null, "REVOKED", "ABSENCE", Map.of()));
        }
    }

    /** P1 (F48, A-02, feature flag): near-term new capacity is offered to the waiting list before public search. */
    @EventListener
    void on(CapacityAdded e) {
        if (!props.features().nearTermCapacityToWaitlist()) return;
        Instant now = time.now();
        Instant limit = now.plus(java.time.Duration.ofDays(props.nearTermCapacityDays()));
        for (CapacityAdded.NewSlot s : e.slots()) {
            if (!s.start().isBefore(limit) || !s.start().isAfter(now.plus(props.bookingCutoff()))) continue;
            if (!booking.moveSlot(s.slotId(), Set.of("AVAILABLE"), "RECOVERY")) continue;
            UUID id = jdbc.sql("""
                    INSERT INTO vacancy (clinic_id, slot_id, cause, status, opened_at)
                    VALUES (?, ?, 'NEW_CAPACITY', 'RECOVERY', ?) RETURNING id""")
                    .params(e.clinicId(), s.slotId(), Timestamp.from(now)).query(UUID.class).single();
            outbox.enqueue(OutboxWriter.Job.now(e.clinicId(), "RECOVERY_NEXT", "VACANCY", id,
                    "RECOVERY_NEXT:vacancy:" + id + ":open", Map.of("vacancyId", id.toString())));
        }
    }

    private void fulfilEarlierEntries(UUID visitId, Instant now, String why) {
        jdbc.sql("""
                UPDATE wait_entry SET status = 'FULFILLED', closed_at = ?, version = version + 1, updated_at = now()
                WHERE original_visit_id = ? AND status = 'ACTIVE'""").params(Timestamp.from(now), visitId).update();
    }
}
