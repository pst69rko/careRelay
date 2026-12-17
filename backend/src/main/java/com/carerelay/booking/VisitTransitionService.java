package com.carerelay.booking;

import com.carerelay.booking.BookingStore.VisitRow;
import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Check-in, undo, start, complete, no-show, left unseen and staff cancellation of a checked-in visit (F21-F23).
 * The rules live in {@link VisitState}; this service only authorises, locks and records.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class VisitTransitionService {
    private final BookingStore store;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final DecisionEventWriter audit;

    public VisitTransitionService(BookingStore store, ClinicTime time, CareRelayProperties props,
                                  DecisionEventWriter audit) {
        this.store = store;
        this.time = time;
        this.props = props;
        this.audit = audit;
    }

    public record Result(UUID appointmentId, String status, int version) {}

    public Result transition(Actor actor, UUID visitId, String target, Integer version, String reasonCode) {
        VisitState to;
        try {
            to = VisitState.valueOf(target);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw ApiException.invalid("targetState", "unknown state");
        }
        VisitRow peek = store.findVisit(actor.clinicId(), visitId).orElseThrow(ApiException::notFound);
        if (actor.isPatient()) throw ApiException.forbidden();
        if (actor.isDoctor() && !peek.doctorId().equals(actor.doctorId())) throw ApiException.notFound();
        store.lockDoctor(peek.doctorId());
        store.lockPatient(peek.patientId());
        store.lockSlot(peek.slotId());
        VisitRow v = store.lockVisit(visitId);
        Instant now = time.now();
        if (version != null && version != v.version()) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCode.STALE_VERSION,
                    "This visit changed in the meantime. Reload and try again.", null, "REFRESH", null);
        }
        VisitState from = VisitState.valueOf(v.status());
        VisitState.Transition t = from.manualTo(to)
                .orElseThrow(() -> BookingService.invalidTransition(from.name(), to.name()));
        if (t.role() != actor.role()) throw ApiException.forbidden();
        if (!t.guard().allows(new VisitState.Clock(now, v.start(), v.end(), props.checkinEarly()))) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION, "Not allowed now: " + t.rule()
                    + ".", null, null, Map.of("from", from.name(), "to", to.name()));
        }
        if (to == VisitState.CANCELLED_PROVIDER && (reasonCode == null || reasonCode.isBlank())) {
            throw ApiException.invalid("reasonCode", "give a reason for the cancellation");
        }
        store.setVisitStatus(v.id(), to.name(), reasonCode, now);
        if (to == VisitState.CANCELLED_PROVIDER) {
            // the clinic removed this capacity; the slot is not "booked" any more (integrity check c)
            store.moveSlot(v.slotId(), java.util.Set.of("BOOKED"), "BLOCKED");
        }
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), v.patientId(), "APPOINTMENT",
                v.id(), "VISIT_" + to.name(), from.name(), to.name(), reasonCode, Map.of()));
        return new Result(v.id(), to.name(), v.version() + 1);
    }
}
