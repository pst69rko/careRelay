package com.carerelay.booking;

import com.carerelay.booking.BookingStore.ReservationRow;
import com.carerelay.booking.BookingStore.SlotRow;
import com.carerelay.booking.BookingStore.VisitRow;
import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.outbox.OutboxWriter;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only code that turns a reservation into a visit (spec 11: "recovery and disruption call the booking service;
 * they never write appointments directly"). Ordinary checkout, staff-assisted booking, a waitlist offer, an absence
 * proposal and a walk-in all go through {@link #consume}, so they share every check and the same transaction shape.
 *
 * <p>Methods are {@code MANDATORY}-transactional: the caller (usually {@code IdempotencyGuard}) opens the
 * transaction, so the idempotency record, business rows, audit and outbox commit together.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class BookingService {
    public static final Set<String> PROVIDER_REASONS =
            Set.of("DOCTOR_LEAVE", "DOCTOR_SICK", "PROVIDER_CANCEL", "CLINIC_CLOSURE");

    private final BookingStore store;
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final DecisionEventWriter audit;
    private final OutboxWriter outbox;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<DisruptionCaseGuard> caseGuard;
    private final SecureRandom random = new SecureRandom();

    public BookingService(BookingStore store, JdbcClient jdbc, ClinicTime time, CareRelayProperties props,
                          DecisionEventWriter audit, OutboxWriter outbox, ApplicationEventPublisher events,
                          ObjectProvider<DisruptionCaseGuard> caseGuard) {
        this.store = store;
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
        this.audit = audit;
        this.outbox = outbox;
        this.events = events;
        this.caseGuard = caseGuard;
    }

    // =========================================================================================================
    // Public views
    // =========================================================================================================

    /**
     * @param minutes how long the visit is; null means the length of the time itself, or of the visit being moved
     * @param refill  staff give a cancelled time to somebody directly, although it is kept for the waiting list
     */
    public record HoldRequest(UUID slotId, UUID priorVisitId, UUID patientId, UUID caseId, Integer minutes,
                              boolean refill) {
        public HoldRequest(UUID slotId, UUID priorVisitId, UUID patientId, UUID caseId) {
            this(slotId, priorVisitId, patientId, caseId, null, false);
        }
    }

    public record HoldView(UUID holdId, String kind, String state, UUID slotId, UUID patientId, String patientAlias,
                           UUID priorVisitId, UUID caseId, OffsetDateTime expiresAt, OffsetDateTime serverNow,
                           OffsetDateTime startAt, OffsetDateTime endAt, UUID doctorId, String doctorName,
                           String location, CurrentVisit currentVisit) {}

    public record CurrentVisit(UUID id, OffsetDateTime startAt, OffsetDateTime endAt, String status,
                               String referenceCode) {}

    public record Booked(UUID appointmentId, String status, UUID slotId, UUID priorVisitId, String referenceCode,
                         OffsetDateTime startAt, OffsetDateTime endAt) {}

    public record Cancelled(UUID appointmentId, String status, UUID vacancyId, boolean late) {}

    // =========================================================================================================
    // Hold (F14, F17, F18 and case moves)
    // =========================================================================================================

    record HoldTarget(Actor actor, UUID patientId, SlotRow slot, VisitRow prior, UUID caseId) {}

    public HoldView hold(Actor actor, HoldRequest req) {
        return new BookingCommand<HoldTarget, HoldView>(time::now) {
            @Override
            protected HoldTarget discover() {
                UUID patientId = resolvePatient(actor, req.patientId());
                SlotRow slot = store.findSlot(actor.clinicId(), req.slotId()).orElseThrow(ApiException::notFound);
                if (req.caseId() != null && !actor.isAdmin()) throw ApiException.forbidden();
                return new HoldTarget(actor, patientId, slot, null, req.caseId());
            }

            @Override
            protected HoldTarget lock(HoldTarget t) {
                boolean active = store.lockDoctor(t.slot().doctorId());
                store.lockPatient(t.patientId());
                SlotRow slot = store.lockSlot(t.slot().id());
                expireDueFor(t.patientId(), slot.id());
                slot = store.lockSlot(slot.id()); // re-read after lazy expiry may have freed it
                if (req.refill() && t.actor().isAdmin() && "RECOVERY".equals(slot.status())) {
                    store.moveSlot(slot.id(), Set.of("RECOVERY"), "AVAILABLE"); // same transaction: nobody can see it free
                    slot = store.lockSlot(slot.id());
                }
                VisitRow prior = req.priorVisitId() == null ? null : store.lockVisit(req.priorVisitId());
                if (!active) throw new ApiException(HttpStatus.CONFLICT, ErrorCode.SLOT_TAKEN,
                        "This doctor is not taking bookings.");
                return new HoldTarget(t.actor(), t.patientId(), slot, prior, t.caseId());
            }

            @Override
            protected void guard(HoldTarget t, Instant now) {
                if (t.actor().isPatient() && store.holdsCreatedSince(t.patientId(), now.minus(Duration.ofMinutes(10)))
                        >= props.rateLimits().holdsPer10m()) {
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.RATE_LIMITED,
                            "Too many holds in a short time. Wait a few minutes and try again.");
                }
                checkSlotBookable(t.slot(), now, cutoffFor(t.actor()));
                checkNoLiveReservation(t.patientId());
                if (t.prior() != null) checkPrior(t, t.slot());
            }

            @Override
            protected HoldView apply(HoldTarget found, Instant now) {
                HoldTarget t = new HoldTarget(found.actor(), found.patientId(),
                        fit(found.slot(), req.minutes(), found.prior()), found.prior(), found.caseId());
                checkNoOverlap(t.patientId(), t.slot(), t.prior() == null ? null : t.prior().id());
                Instant expires = min(now.plus(props.holdTtl()), t.slot().start().minus(cutoffFor(t.actor())));
                UUID id = insertReservation(t.slot(), t.patientId(), "HOLD", t.prior() == null ? null : t.prior().id(),
                        t.caseId(), t.actor().userId(), expires);
                store.moveSlot(t.slot().id(), Set.of("AVAILABLE"), "HELD");
                audit.write(new DecisionEventWriter.Event(t.actor().clinicId(), t.actor().userId(), t.patientId(),
                        "RESERVATION", id, "HOLD_CREATED", null, "ACTIVE", null,
                        detail("slotId", t.slot().id(), "priorVisitId", t.prior() == null ? null : t.prior().id(),
                                "caseId", t.caseId())));
                return view(t.actor(), id);
            }
        }.run();
    }

    /**
     * Hold and visit in one commit, for staff with the patient in front of them or on the phone: nothing is left on hold
     * and a time that was just taken changes nothing.
     */
    public Booked bookNow(Actor actor, HoldRequest req, String channelOverride, String causeCode, String purpose) {
        return consume(actor, hold(actor, req).holdId(), channelOverride, causeCode, purpose);
    }

    /** The time in the length asked for: a visit that is moved keeps its length (F18). */
    private SlotRow fit(SlotRow slot, Integer asked, VisitRow prior) {
        int minutes = prior != null ? prior.minutes() : asked != null ? asked : slot.minutes();
        if (minutes % 15 != 0 || minutes < 15 || minutes > 240) {
            throw ApiException.invalid("minutes", "must be a multiple of 15, up to 240");
        }
        if (minutes < slot.minutes()) {
            throw ApiException.invalid("minutes", "this doctor's times are " + slot.minutes() + " minutes long");
        }
        return store.join(slot, minutes).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, ErrorCode.SLOT_TAKEN,
                "There is not enough free time here for a visit of " + minutes + " minutes.", null, "REFRESH", null));
    }

    /** Hold or reservation detail with serverNow, for the review screen. Owner or admin only (else 404). */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public HoldView view(Actor actor, UUID reservationId) {
        ReservationRow r = store.findReservation(actor.clinicId(), reservationId).orElseThrow(ApiException::notFound);
        if (actor.isPatient() && !r.patientId().equals(actor.patientId())) throw ApiException.notFound();
        if (actor.isDoctor()) throw ApiException.notFound();
        record Extra(Instant start, Instant end, UUID doctorId, String doctor, String location, String alias) {}
        Extra x = jdbc.sql("""
                SELECT s.start_at, s.end_at, d.id, d.display_name, l.name, p.display_name
                FROM slot s JOIN doctor d ON d.id = s.doctor_id JOIN location l ON l.id = s.location_id
                JOIN patient p ON p.id = ? WHERE s.id = ?""")
                .params(r.patientId(), r.slotId())
                .query((rs, n) -> new Extra(rs.getTimestamp(1).toInstant(), rs.getTimestamp(2).toInstant(),
                        rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5), rs.getString(6)))
                .single();
        CurrentVisit current = r.priorVisitId() == null ? null : store.findVisit(actor.clinicId(), r.priorVisitId())
                .map(v -> new CurrentVisit(v.id(), time.local(v.start()), time.local(v.end()), v.status(),
                        v.referenceCode()))
                .orElse(null);
        String state = r.state();
        if ("ACTIVE".equals(state) && !time.now().isBefore(r.expiresAt())) state = "EXPIRED";
        return new HoldView(r.id(), r.kind(), state, r.slotId(), r.patientId(), x.alias(), r.priorVisitId(),
                r.caseId(), time.local(r.expiresAt()), time.serverNow(), time.local(x.start()), time.local(x.end()),
                x.doctorId(), x.doctor(), x.location(), current);
    }

    // =========================================================================================================
    // Confirm (F15) and the shared consume step
    // =========================================================================================================

    public Booked confirm(Actor actor, UUID holdId, String purpose) {
        ReservationRow r = store.findReservation(actor.clinicId(), holdId).orElseThrow(ApiException::notFound);
        if (!"HOLD".equals(r.kind())) throw ApiException.notFound();
        return consume(actor, holdId, null, null, purpose);
    }

    /**
     * Turns an ACTIVE reservation (HOLD, OFFER or PROPOSAL) into a BOOKED visit in one commit. For a reservation
     * bound to a prior visit this is a move: the old visit becomes MOVED in the same transaction.
     *
     * @param channelOverride booking_channel to record (e.g. WALK_IN); null derives it from kind and actor
     * @param causeCode       why the visit exists (e.g. EARLIER_OFFER); null derives it
     */
    public Booked consume(Actor actor, UUID reservationId, String channelOverride, String causeCode) {
        return consume(actor, reservationId, channelOverride, causeCode, null);
    }

    /** @param purpose why the patient comes; null keeps the purpose of the visit being moved, if any */
    public Booked consume(Actor actor, UUID reservationId, String channelOverride, String causeCode, String purpose) {
        record Target(ReservationRow resv, SlotRow slot, VisitRow prior) {}
        return new BookingCommand<Target, Booked>(time::now) {
            @Override
            protected Target discover() {
                ReservationRow r = store.findReservation(actor.clinicId(), reservationId)
                        .orElseThrow(ApiException::notFound);
                if (actor.isPatient() && !r.patientId().equals(actor.patientId())) throw ApiException.notFound();
                if (actor.isDoctor()) throw ApiException.notFound();
                SlotRow slot = store.findSlot(actor.clinicId(), r.slotId()).orElseThrow(ApiException::notFound);
                return new Target(r, slot, null);
            }

            @Override
            protected Target lock(Target t) {
                store.lockDoctor(t.slot().doctorId());
                store.lockPatient(t.resv().patientId());
                SlotRow slot = store.lockSlot(t.slot().id());
                ReservationRow r = store.lockReservation(t.resv().id());
                VisitRow prior = r.priorVisitId() == null ? null : store.lockVisit(r.priorVisitId());
                return new Target(r, slot, prior);
            }

            @Override
            protected void guard(Target t, Instant now) {
                ReservationRow r = t.resv();
                boolean offer = !"HOLD".equals(r.kind());
                if (!"ACTIVE".equals(r.state()) || !now.isBefore(r.expiresAt())) {
                    if (offer) {
                        boolean expired = "EXPIRED".equals(r.state())
                                || ("ACTIVE".equals(r.state()) && !now.isBefore(r.expiresAt()));
                        throw new ApiException(HttpStatus.CONFLICT,
                                expired ? ErrorCode.OFFER_EXPIRED : ErrorCode.OFFER_CLOSED,
                                expired ? "This offer has ended. Your current appointment is unchanged."
                                        : "This offer is closed. Your current appointment is unchanged.",
                                null, "REFRESH", null);
                    }
                    throw new ApiException(HttpStatus.CONFLICT, ErrorCode.HOLD_EXPIRED,
                            "Your hold has ended and the time was released. Please choose a time again.", null,
                            "REFRESH", null);
                }
                // an offer or a proposal carries its own deadline, checked above
                Duration cutoff = "HOLD".equals(r.kind()) ? cutoffFor(actor) : Duration.ZERO;
                if (!t.slot().start().isAfter(now.plus(cutoff))) {
                    throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CUTOFF_PASSED,
                            "It is too close to the start time to book.");
                }
                if (t.prior() != null) {
                    boolean caseMove = r.caseId() != null;
                    String need = caseMove ? "DISRUPTED" : "BOOKED";
                    if (!need.equals(t.prior().status())) {
                        throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                                "Your current visit changed in the meantime, so it cannot be moved.");
                    }
                }
                checkNoOverlap(r.patientId(), t.slot(), r.priorVisitId());
                if (store.activeVisitOnSlot(t.slot().id()).isPresent()) {
                    throw slotTaken();
                }
            }

            @Override
            protected Booked apply(Target t, Instant now) {
                return book(actor, t.resv(), t.slot(), t.prior(), now, channelOverride, causeCode, purpose);
            }
        }.run();
    }

    private Booked book(Actor actor, ReservationRow r, SlotRow slot, VisitRow prior, Instant now,
                        String channelOverride, String causeCode, String purpose) {
        String channel = channelOverride != null ? channelOverride : switch (r.kind()) {
            case "OFFER" -> "WAITLIST";
            case "PROPOSAL" -> "PROPOSAL";
            default -> actor.isAdmin() ? "STAFF" : "SELF";
        };
        String cause = causeCode != null ? causeCode
                : prior == null ? "NEW_BOOKING"
                : r.caseId() != null ? "CASE_MOVE"
                : "OFFER".equals(r.kind()) ? "EARLIER_OFFER" : "PATIENT_MOVE";
        UUID vacancyId = jdbc.sql("SELECT id FROM vacancy WHERE slot_id = ? AND status IN ('RECOVERY','PUBLIC')")
                .param(slot.id()).query(UUID.class).optional().orElse(null);
        UUID visitId = insertVisit(slot, r.patientId(), prior == null ? null : prior.id(), actor.userId(), channel,
                vacancyId, cause, purpose == null || purpose.isBlank() ? null : purpose.trim());
        store.closeReservationConsumed(r.id(), now);
        store.moveSlot(slot.id(), Set.of("HELD", "OFFERED"), "BOOKED");
        String reference = jdbc.sql("SELECT reference_code FROM appointment WHERE id = ?").param(visitId)
                .query(String.class).single();
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), r.patientId(), "APPOINTMENT",
                visitId, "VISIT_BOOKED", null, "BOOKED", cause,
                detail("channel", channel, "reservationId", r.id(), "priorVisitId",
                        prior == null ? null : prior.id(), "reference", reference)));
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), r.patientId(), "RESERVATION",
                r.id(), "RESERVATION_CONSUMED", "ACTIVE", "CONSUMED", null, Map.of()));

        UUID user = patientUser(r.patientId());
        String doctor = doctorName(slot.doctorId());
        if (prior != null) {
            store.setVisitStatus(prior.id(), "MOVED", cause, now);
            audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), r.patientId(),
                    "APPOINTMENT", prior.id(), "VISIT_MOVED", prior.status(), "MOVED", cause,
                    detail("successorId", visitId)));
            if (r.caseId() == null) {
                // a patient move frees the old time for manual review (not automatic recovery: no offer chains)
                store.moveSlot(prior.slotId(), Set.of("BOOKED"), "REVIEW");
            }
            revokeBoundReservations(actor, prior.id(), r.id(), now, "LINKED_VISIT_MOVED");
            outbox.notify(actor.clinicId(), "BOOKING_MOVED", "APPOINTMENT", visitId, "BOOKING_MOVED:" + visitId,
                    user, "Visit moved: " + reference,
                    "Your visit with " + doctor + " moved from " + time.label(prior.start()) + " to "
                            + time.label(slot.start()) + ". Reference " + reference + ".",
                    "/visits/" + visitId, null, null);
        } else {
            outbox.notify(actor.clinicId(), "BOOKING_CONFIRMED", "APPOINTMENT", visitId,
                    "BOOKING_CONFIRMED:" + visitId, user, "Visit confirmed: " + reference,
                    "Your visit with " + doctor + " on " + time.label(slot.start()) + " is booked. Reference "
                            + reference + ".",
                    "/visits/" + visitId, null, null);
        }
        Instant remindAt = slot.start().minus(props.reminderBefore());
        if (remindAt.isAfter(now)) {
            outbox.notify(actor.clinicId(), "VISIT_REMINDER", "APPOINTMENT", visitId, "VISIT_REMINDER:" + visitId, user,
                    "Reminder: your visit is in one hour", "Your visit with " + doctor + " is on " + time.label(slot.start())
                            + ". Reference " + reference + ".",
                    "/visits/" + visitId, remindAt, visitId);
        }
        events.publishEvent(new VisitBooked(actor.clinicId(), visitId, slot.id(), r.patientId(), slot.doctorId(),
                slot.start(), slot.end(), channel, prior == null ? null : prior.id(), r.id(), r.kind(),
                actor.userId(), actor.isAdmin()));
        if (prior != null) {
            events.publishEvent(new VisitMoved(actor.clinicId(), prior.id(), visitId, prior.slotId(), r.patientId(),
                    slot.doctorId(), prior.start(), slot.start(), r.caseId(), actor.userId()));
        }
        return new Booked(visitId, "BOOKED", slot.id(), prior == null ? null : prior.id(), reference,
                time.local(slot.start()), time.local(slot.end()));
    }

    // =========================================================================================================
    // Release and close
    // =========================================================================================================

    /** F16: the user lets a hold go. Idempotent: releasing a closed hold changes nothing. */
    public void release(Actor actor, UUID holdId) {
        ReservationRow r = store.findReservation(actor.clinicId(), holdId).orElseThrow(ApiException::notFound);
        if (actor.isPatient() && !r.patientId().equals(actor.patientId())) throw ApiException.notFound();
        if (actor.isDoctor() || !"HOLD".equals(r.kind())) throw ApiException.notFound();
        close(r.id(), "RELEASED", actor.userId(), "USER_RELEASED");
    }

    /**
     * Closes an ACTIVE reservation without booking (RELEASED, EXPIRED or REVOKED) and gives the slot back:
     * HOLD and PROPOSAL slots become AVAILABLE, OFFER slots go back to RECOVERY for the next candidate.
     * Publishes {@link ReservationClosed}. Safe to call on a closed reservation (no-op).
     */
    public boolean close(UUID reservationId, String state, UUID actorId, String reason) {
        ReservationRow peek = store.lockReservationNoWaitPeek(reservationId);
        store.lockSlot(peek.slotId());
        ReservationRow r = store.lockReservation(reservationId);
        if (!"ACTIVE".equals(r.state())) return false;
        Instant now = time.now();
        store.closeReservation(r.id(), state, now, reason);
        if ("OFFER".equals(r.kind())) {
            store.moveSlot(r.slotId(), Set.of("OFFERED"), "RECOVERY");
        } else {
            store.moveSlot(r.slotId(), Set.of("HELD"), "AVAILABLE");
        }
        audit.write(new DecisionEventWriter.Event(r.clinicId(), actorId, r.patientId(), "RESERVATION", r.id(),
                "RESERVATION_" + state, "ACTIVE", state, reason, detail("kind", r.kind(), "slotId", r.slotId())));
        events.publishEvent(new ReservationClosed(r.clinicId(), r.id(), r.kind(), r.slotId(), r.patientId(), state,
                r.caseId()));
        return true;
    }

    /** Lazy expiry under lock (spec 6.1): closes expired ACTIVE reservations of this patient and this slot. */
    private void expireDueFor(UUID patientId, UUID slotId) {
        Instant now = time.now();
        List<ReservationRow> due = new ArrayList<>();
        store.activeReservationsOfPatient(patientId).stream().filter(r -> !now.isBefore(r.expiresAt()))
                .forEach(due::add);
        store.activeReservationsOnSlot(slotId).stream().filter(r -> !now.isBefore(r.expiresAt()))
                .forEach(due::add);
        due.stream().map(ReservationRow::id).distinct().sorted()
                .forEach(id -> close(id, "EXPIRED", null, "DEADLINE_PASSED"));
    }

    private void revokeBoundReservations(Actor actor, UUID visitId, UUID except, Instant now, String reason) {
        for (ReservationRow other : store.activeReservationsBoundTo(visitId)) {
            if (!other.id().equals(except)) close(other.id(), "REVOKED", actor == null ? null : actor.userId(), reason);
        }
    }

    // =========================================================================================================
    // Cancel (F19)
    // =========================================================================================================

    /**
     * Cancels a visit. A patient may cancel their own until it starts. The clinic may cancel any visit that is not
     * completed, for any {@link CancelReason}; the reason decides what happens to the time.
     */
    public Cancelled cancel(Actor actor, UUID visitId, String reasonCode, Integer version) {
        if (reasonCode != null && PROVIDER_REASONS.contains(reasonCode)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.USE_ABSENCE_ENDPOINT,
                    "A doctor's absence is recorded as time off (Block time), not as single cancellations.");
        }
        CancelReason reason = CancelReason.of(reasonCode).filter(r -> actor.isAdmin() || r.patientMayUse())
                .orElseThrow(() -> ApiException.invalid("reasonCode", "choose a reason"));
        record Target(VisitRow visit, List<ReservationRow> bound) {}
        return new BookingCommand<Target, Cancelled>(time::now) {
            @Override
            protected Target discover() {
                VisitRow v = store.findVisit(actor.clinicId(), visitId).orElseThrow(ApiException::notFound);
                if (actor.isPatient() && !v.patientId().equals(actor.patientId())) throw ApiException.notFound();
                if (actor.isDoctor()) throw ApiException.forbidden();
                return new Target(v, store.activeReservationsBoundTo(v.id()));
            }

            @Override
            protected Target lock(Target t) {
                store.lockDoctor(t.visit().doctorId());
                store.lockPatient(t.visit().patientId());
                List<UUID> slots = new ArrayList<>();
                slots.add(t.visit().slotId());
                t.bound().forEach(b -> slots.add(b.slotId()));
                store.lockSlots(slots);
                return new Target(store.lockVisit(t.visit().id()), t.bound());
            }

            @Override
            protected void guard(Target t, Instant now) {
                VisitRow v = t.visit();
                if (reason.result.name().equals(v.status())) return; // repeated cancel: stored result
                if (version != null && version != v.version()) {
                    throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCode.STALE_VERSION,
                            "This visit changed in the meantime. Reload and try again.", null, "REFRESH", null);
                }
                boolean started = !now.isBefore(v.start());
                boolean allowed = actor.isAdmin() ? VisitState.valueOf(v.status()).isActive()
                        : "BOOKED".equals(v.status()) && !started;
                if (!allowed) throw invalidTransition(v.status(), reason.result.name());
                if (reason == CancelReason.DID_NOT_COME && !started) {
                    throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                            "The visit has not started yet, so the patient can still come.");
                }
            }

            @Override
            protected Cancelled apply(Target t, Instant now) {
                VisitRow v = t.visit();
                String to = reason.result.name();
                if (to.equals(v.status())) return new Cancelled(v.id(), to, vacancyOf(v.id()), false);
                VisitCancelled.Freed freed = freed(reason, v, now);
                store.setVisitStatus(v.id(), to, reason.name(), now);
                store.moveSlot(v.slotId(), Set.of("BOOKED"), switch (freed) {
                    case REFILL -> "RECOVERY";
                    case LATE -> "AVAILABLE";
                    case NONE -> reason.refill ? "AVAILABLE" : "BLOCKED"; // free again for whatever is left of it
                });
                audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), v.patientId(),
                        "APPOINTMENT", v.id(), "VISIT_CANCELLED", v.status(), to, reason.name(),
                        detail("late", freed == VisitCancelled.Freed.LATE, "staffAssisted", actor.isAdmin())));
                revokeBoundReservations(actor, v.id(), null, now, "LINKED_VISIT_CANCELLED");
                if (reason.tellPatient) {
                    outbox.notify(actor.clinicId(), "BOOKING_CANCELLED", "APPOINTMENT", v.id(),
                            "BOOKING_CANCELLED:" + v.id(), patientUser(v.patientId()),
                            "Visit cancelled: " + v.referenceCode(),
                            "Your visit with " + doctorName(v.doctorId()) + " on " + time.label(v.start())
                                    + " is cancelled.", "/visits/" + v.id(), null, null);
                }
                events.publishEvent(new VisitCancelled(actor.clinicId(), v.id(), v.slotId(), v.patientId(),
                        v.doctorId(), v.start(), v.end(), freed, actor.userId()));
                return new Cancelled(v.id(), to, vacancyOf(v.id()), freed == VisitCancelled.Freed.LATE);
            }
        }.run();
    }

    private VisitCancelled.Freed freed(CancelReason reason, VisitRow v, Instant now) {
        if (!reason.refill || !v.start().isAfter(now)) return VisitCancelled.Freed.NONE;
        // somebody at the desk decides who to ask, and can judge a short notice better than a rule
        boolean late = props.recoveryMode() == CareRelayProperties.RecoveryMode.AUTOMATIC
                && !v.start().isAfter(now.plus(props.bookingCutoff()));
        return late ? VisitCancelled.Freed.LATE : VisitCancelled.Freed.REFILL;
    }

    private UUID vacancyOf(UUID visitId) {
        return jdbc.sql("SELECT id FROM vacancy WHERE source_visit_id = ?").param(visitId).query(UUID.class)
                .optional().orElse(null);
    }

    // =========================================================================================================
    // API for the recovery (waitlist) module
    // =========================================================================================================

    /**
     * Creates the exclusive OFFER reservation for a waitlist offer: slot RECOVERY to OFFERED. The caller (recovery
     * coordinator) has already locked doctor, patient and slot in order, and re-checked eligibility under lock.
     */
    public UUID reserveForOffer(UUID clinicId, UUID slotId, UUID patientId, UUID priorVisitId, Instant expiresAt) {
        SlotRow slot = store.lockSlot(slotId);
        if (!"RECOVERY".equals(slot.status())) throw slotTaken();
        UUID id = insertReservation(slot, patientId, "OFFER", priorVisitId, null, patientUser(patientId), expiresAt);
        store.moveSlot(slotId, Set.of("RECOVERY"), "OFFERED");
        return id;
    }

    /** Locks the rows the recovery coordinator needs, in the global order (doctor, then patient). */
    public void lockForRecovery(UUID doctorId, UUID patientId) {
        store.lockDoctor(doctorId);
        if (patientId != null) store.lockPatient(patientId);
    }

    /** Guarded slot state change for slots that carry an open vacancy (RECOVERY, REVIEW, AVAILABLE). */
    public boolean moveSlot(UUID slotId, Set<String> from, String to) {
        store.lockSlot(slotId);
        return store.moveSlot(slotId, from, to);
    }

    // =========================================================================================================
    // API for the disruption module (absences, F33-F36, A-07)
    // =========================================================================================================

    public record AffectedVisit(UUID visitId, UUID patientId, String patientAlias, OffsetDateTime startAt,
                                OffsetDateTime endAt, String status, String referenceCode) {}

    public record AbsenceImpact(int freeSlots, int holds, int offers, List<AffectedVisit> visits,
                                List<AffectedVisit> activeSessions, List<UUID> slotIds) {}

    /** What an absence over [from, to) would touch. Read-only. */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public AbsenceImpact previewAbsence(UUID clinicId, UUID doctorId, Instant from, Instant to) {
        Instant now = time.now();
        List<SlotRow> slots = jdbc.sql(BookingStore.SLOT + """
                 WHERE s.clinic_id = ? AND s.doctor_id = ? AND s.status NOT IN ('RETIRED','BLOCKED')
                   AND s.start_at < ? AND s.end_at > ? AND s.end_at > ? ORDER BY s.start_at""")
                .params(clinicId, doctorId, Timestamp.from(to), Timestamp.from(from), Timestamp.from(now))
                .query(store::slot).list();
        int free = 0, holds = 0, offers = 0;
        List<AffectedVisit> visits = new ArrayList<>();
        List<AffectedVisit> sessions = new ArrayList<>();
        for (SlotRow s : slots) {
            switch (s.status()) {
                case "AVAILABLE", "RECOVERY", "REVIEW" -> free++;
                case "HELD" -> holds++;
                case "OFFERED" -> offers++;
                default -> { }
            }
            for (VisitRow v : jdbc.sql(BookingStore.VISIT + " WHERE slot_id = ? AND status IN "
                    + "('BOOKED','CHECKED_IN','IN_PROGRESS')").param(s.id()).query(store::visit).list()) {
                AffectedVisit a = affected(v);
                if ("BOOKED".equals(v.status())) visits.add(a);
                else sessions.add(a);
            }
        }
        return new AbsenceImpact(free, holds, offers, visits, sessions, slots.stream().map(SlotRow::id).toList());
    }

    /**
     * Applies an absence: revokes holds and offers on the affected slots, marks booked visits DISRUPTED, blocks
     * every affected slot. Rejects the whole operation if a visit in the interval is CHECKED_IN or IN_PROGRESS
     * (409 ACTIVE_SESSION: staff decide those visits first). Never creates a vacancy.
     */
    public AbsenceImpact applyAbsence(Actor actor, UUID doctorId, Instant from, Instant to, String reasonCode) {
        store.lockDoctor(doctorId);
        AbsenceImpact preview = previewAbsence(actor.clinicId(), doctorId, from, to);
        if (!preview.activeSessions().isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ACTIVE_SESSION,
                    "A patient is checked in or being seen in this time. Record that visit's outcome first, or "
                            + "start the block later.", null, null, Map.of("visits", preview.activeSessions()));
        }
        List<UUID> patients = preview.visits().stream().map(AffectedVisit::patientId).toList();
        // reservations on these slots and reservations bound to the disrupted visits (EARLIER offers elsewhere)
        List<ReservationRow> resv = new ArrayList<>();
        for (UUID s : preview.slotIds()) resv.addAll(store.activeReservationsOnSlot(s));
        for (AffectedVisit v : preview.visits()) resv.addAll(store.activeReservationsBoundTo(v.visitId()));
        List<UUID> lockPatients = new ArrayList<>(patients);
        resv.forEach(r -> lockPatients.add(r.patientId()));
        store.lockPatients(lockPatients);
        List<UUID> lockSlots = new ArrayList<>(preview.slotIds());
        resv.forEach(r -> lockSlots.add(r.slotId()));
        store.lockSlots(lockSlots);
        Instant now = time.now();
        int holds = 0, offers = 0;
        for (ReservationRow r : resv.stream().map(ReservationRow::id).distinct().sorted()
                .map(store::lockReservation).toList()) {
            if (close(r.id(), "REVOKED", actor.userId(), "ABSENCE")) {
                if ("OFFER".equals(r.kind())) offers++;
                else holds++;
            }
        }
        List<AffectedVisit> disrupted = new ArrayList<>();
        for (AffectedVisit a : preview.visits()) {
            VisitRow v = store.lockVisit(a.visitId());
            if (!"BOOKED".equals(v.status())) continue;
            store.setVisitStatus(v.id(), "DISRUPTED", reasonCode, now);
            audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), v.patientId(), "APPOINTMENT",
                    v.id(), "VISIT_DISRUPTED", "BOOKED", "DISRUPTED", reasonCode, Map.of()));
            disrupted.add(a);
        }
        for (UUID s : preview.slotIds()) {
            store.moveSlot(s, Set.of("AVAILABLE", "HELD", "RECOVERY", "OFFERED", "REVIEW", "BOOKED"), "BLOCKED");
        }
        events.publishEvent(new SlotsBlocked(actor.clinicId(), doctorId, preview.slotIds()));
        return new AbsenceImpact(preview.freeSlots(), holds, offers, disrupted, List.of(), preview.slotIds());
    }

    /** Lifting an absence: BLOCKED slots without an active visit become RETIRED (generation then refills). */
    public int retireBlocked(UUID clinicId, UUID doctorId, Instant from, Instant to) {
        store.lockDoctor(doctorId);
        return jdbc.sql("""
                UPDATE slot s SET status = 'RETIRED', retired_at = ?, version = version + 1, updated_at = now()
                WHERE s.clinic_id = ? AND s.doctor_id = ? AND s.status = 'BLOCKED' AND s.start_at < ? AND s.end_at > ?
                  AND NOT EXISTS (SELECT 1 FROM appointment a WHERE a.slot_id = s.id
                                  AND a.status IN ('BOOKED','CHECKED_IN','IN_PROGRESS'))""")
                .params(Timestamp.from(time.now()), clinicId, doctorId, Timestamp.from(to), Timestamp.from(from))
                .update();
    }

    /** Case resolved by cancellation: DISRUPTED to CANCELLED_PROVIDER. */
    public void cancelDisrupted(Actor actor, UUID visitId, String outcome) {
        VisitRow peek = store.findVisit(actor.clinicId(), visitId).orElseThrow(ApiException::notFound);
        store.lockDoctor(peek.doctorId());
        store.lockPatient(peek.patientId());
        store.lockSlot(peek.slotId());
        VisitRow v = store.lockVisit(visitId);
        if (!"DISRUPTED".equals(v.status())) throw invalidTransition(v.status(), "CANCELLED_PROVIDER");
        store.setVisitStatus(v.id(), "CANCELLED_PROVIDER", outcome, time.now());
        revokeBoundReservations(actor, v.id(), null, time.now(), "LINKED_VISIT_CANCELLED");
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), v.patientId(), "APPOINTMENT",
                v.id(), "VISIT_CANCELLED_PROVIDER", "DISRUPTED", "CANCELLED_PROVIDER", outcome, Map.of()));
    }

    /**
     * P1 (F43): an expiring PROPOSAL reservation for a disrupted visit, on a free slot of the same doctor. The
     * patient accepts or declines it from the inbox; acceptance is an ordinary {@link #consume}.
     */
    public UUID reserveProposal(Actor actor, UUID caseId, UUID visitId, UUID slotId) {
        VisitRow peek = store.findVisit(actor.clinicId(), visitId).orElseThrow(ApiException::notFound);
        SlotRow slotPeek = store.findSlot(actor.clinicId(), slotId).orElseThrow(ApiException::notFound);
        store.lockDoctor(slotPeek.doctorId());
        store.lockPatient(peek.patientId());
        SlotRow slot = store.lockSlot(slotId);
        expireDueFor(peek.patientId(), slotId);
        slot = store.lockSlot(slotId);
        VisitRow prior = store.lockVisit(visitId);
        Instant now = time.now();
        checkSlotBookable(slot, now, props.bookingCutoff());
        checkNoLiveReservation(prior.patientId());
        HoldTarget t = new HoldTarget(actor, prior.patientId(), slot, prior, caseId);
        checkPrior(t, slot);
        slot = fit(slot, null, prior);
        checkNoOverlap(prior.patientId(), slot, prior.id());
        Instant expires = min(now.plus(props.proposalTtl()), slot.start().minus(props.bookingCutoff()));
        UUID id = insertReservation(slot, prior.patientId(), "PROPOSAL", prior.id(), caseId, actor.userId(), expires);
        store.moveSlot(slotId, Set.of("AVAILABLE"), "HELD");
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), prior.patientId(), "RESERVATION",
                id, "PROPOSAL_CREATED", null, "ACTIVE", null, detail("caseId", caseId, "slotId", slotId)));
        return id;
    }

    // =========================================================================================================
    // Checks shared by every path
    // =========================================================================================================

    private UUID resolvePatient(Actor actor, UUID requested) {
        if (actor.isPatient()) {
            if (requested != null && !requested.equals(actor.patientId())) throw ApiException.notFound();
            return actor.patientId();
        }
        if (!actor.isAdmin()) throw ApiException.forbidden();
        if (requested == null) throw ApiException.invalid("patientId", "choose the patient you are booking for");
        if (!store.patientInClinic(actor.clinicId(), requested)) throw ApiException.notFound();
        return requested;
    }

    /** Patients book up to 20 minutes ahead; staff see who is in the waiting room and may book until the start. */
    private Duration cutoffFor(Actor actor) {
        return actor.isAdmin() ? Duration.ZERO : props.bookingCutoff();
    }

    private void checkSlotBookable(SlotRow slot, Instant now, Duration cutoff) {
        if (!slot.start().isAfter(now.plus(cutoff))) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CUTOFF_PASSED, cutoff.isZero()
                    ? "This time has already started, so it can no longer be booked."
                    : "This time starts in 20 minutes or less, so it can no longer be booked.");
        }
        if (!"AVAILABLE".equals(slot.status())) throw slotTaken();
    }

    private void checkNoLiveReservation(UUID patientId) {
        List<ReservationRow> live = store.activeReservationsOfPatient(patientId);
        if (!live.isEmpty()) {
            ReservationRow r = live.getFirst();
            String link = switch (r.kind()) {
                case "OFFER" -> "/inbox/offers/" + offerOfReservation(r.id());
                case "PROPOSAL" -> "/inbox/proposals/" + r.id();
                default -> "/find/hold/" + r.id();
            };
            String what = switch (r.kind()) {
                case "OFFER" -> "an open offer from the waiting list";
                case "PROPOSAL" -> "an open replacement proposal";
                default -> "another time on hold";
            };
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.LIVE_RESERVATION_EXISTS,
                    "You already have " + what + ". Finish or release it first.", null, "OPEN_LINK",
                    Map.of("kind", r.kind(), "reservationId", r.id(), "link", link));
        }
    }

    private UUID offerOfReservation(UUID reservationId) {
        return jdbc.sql("SELECT id FROM offer WHERE reservation_id = ?").param(reservationId).query(UUID.class)
                .optional().orElse(reservationId);
    }

    private void checkPrior(HoldTarget t, SlotRow slot) {
        VisitRow prior = t.prior();
        if (!prior.patientId().equals(t.patientId()) || !prior.clinicId().equals(t.actor().clinicId())) {
            throw ApiException.notFound();
        }
        if (!prior.doctorId().equals(slot.doctorId())) {
            throw ApiException.invalid("slotId", "a move must keep the same doctor");
        }
        if (t.caseId() != null) {
            DisruptionCaseGuard guard = caseGuard.getIfAvailable();
            if (!"DISRUPTED".equals(prior.status()) || guard == null
                    || !guard.isOpenCaseFor(t.actor().clinicId(), t.caseId(), prior.id())) {
                throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                        "This case is not open for this visit.");
            }
        } else if (!"BOOKED".equals(prior.status()) || !prior.start().isAfter(time.now())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                    "Only an upcoming booked visit can be moved.");
        }
    }

    private void checkNoOverlap(UUID patientId, SlotRow slot, UUID ignoreVisit) {
        if (!store.overlappingActiveVisits(patientId, slot.start(), slot.end(), ignoreVisit).isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.VISIT_CONFLICT,
                    "You already have a visit at this time.");
        }
    }

    // =========================================================================================================
    // Inserts
    // =========================================================================================================

    private UUID insertReservation(SlotRow slot, UUID patientId, String kind, UUID priorVisitId, UUID caseId,
                                   UUID actorId, Instant expiresAt) {
        try {
            return jdbc.sql("""
                    INSERT INTO reservation (clinic_id, slot_id, patient_id, kind, prior_visit_id, case_id, actor_id,
                      expires_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                    .params(slot.clinicId(), slot.id(), patientId, kind, priorVisitId, caseId, actorId,
                            Timestamp.from(expiresAt), Timestamp.from(time.now()))
                    .query(UUID.class).single();
        } catch (DataIntegrityViolationException e) {
            throw slotTaken(); // partial unique index: one live reservation per slot and per patient
        }
    }

    private static final char[] ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();

    /** A-15: reference CR-XXXX-XX from unambiguous characters, unique per clinic (retry on the rare clash). */
    private UUID insertVisit(SlotRow slot, UUID patientId, UUID priorId, UUID actorId, String channel,
                             UUID vacancyId, String cause, String purpose) {
        for (int attempt = 0; attempt < 5; attempt++) {
            String ref = "CR-" + code(4) + "-" + code(2);
            Optional<UUID> id;
            try {
                id = jdbc.sql("""
                        INSERT INTO appointment (clinic_id, slot_id, patient_id, doctor_id, start_at, end_at, status,
                          prior_id, reference_code, booked_by, booking_channel, source_vacancy_id, cause_code,
                          purpose, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'BOOKED', ?, ?, ?, ?, ?, ?,
                          COALESCE(?, (SELECT old.purpose FROM appointment old WHERE old.id = ?)), ?, ?)
                        ON CONFLICT (clinic_id, reference_code) DO NOTHING RETURNING id""")
                        .params(slot.clinicId(), slot.id(), patientId, slot.doctorId(), Timestamp.from(slot.start()),
                                Timestamp.from(slot.end()), priorId, ref, actorId, channel, vacancyId, cause,
                                purpose, priorId, Timestamp.from(time.now()), Timestamp.from(time.now()))
                        .query(UUID.class).optional();
            } catch (DataIntegrityViolationException e) {
                // exclusion constraints are the last line of defence: one booking per slot, one patient per time
                throw new ApiException(HttpStatus.CONFLICT, ErrorCode.VISIT_CONFLICT,
                        "This time clashes with another visit.");
            }
            if (id.isPresent()) return id.get();
        }
        throw new IllegalStateException("could not generate a unique booking reference");
    }

    private String code(int n) {
        char[] c = new char[n];
        for (int i = 0; i < n; i++) c[i] = ALPHABET[random.nextInt(ALPHABET.length)];
        return new String(c);
    }

    // =========================================================================================================
    // Small helpers
    // =========================================================================================================

    AffectedVisit affected(VisitRow v) {
        String alias = jdbc.sql("SELECT display_name FROM patient WHERE id = ?").param(v.patientId()).query(String.class)
                .single();
        return new AffectedVisit(v.id(), v.patientId(), alias, time.local(v.start()), time.local(v.end()), v.status(),
                v.referenceCode());
    }

    private UUID patientUser(UUID patientId) {
        return store.patientUser(patientId);
    }

    String doctorName(UUID doctorId) {
        return jdbc.sql("SELECT display_name FROM doctor WHERE id = ?").param(doctorId).query(String.class).single();
    }

    static ApiException slotTaken() {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.SLOT_TAKEN, "This time is no longer available.",
                null, "REFRESH", null);
    }

    static ApiException invalidTransition(String from, String to) {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                "A visit that is " + from.toLowerCase().replace('_', ' ') + " cannot become "
                        + to.toLowerCase().replace('_', ' ') + ".", null, null, Map.of("from", from, "to", to));
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    /** Map.of that tolerates nulls (audit details). */
    static Map<String, Object> detail(Object... kv) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            if (kv[i + 1] != null) m.put((String) kv[i], kv[i + 1] instanceof UUID u ? u.toString() : kv[i + 1]);
        }
        return m;
    }
}
