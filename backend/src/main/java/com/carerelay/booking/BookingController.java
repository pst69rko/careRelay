package com.carerelay.booking;

import com.carerelay.common.idempotency.IdempotencyGuard;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Holds, confirmation, cancellation and visit transitions (spec 15.1). Every write runs through
 * {@link IdempotencyGuard}, which owns the transaction: a retried request with the same Idempotency-Key gets the
 * stored response instead of a second booking.
 */
@RestController
@RequestMapping("/api/v1")
public class BookingController {
    private final BookingService booking;
    private final VisitTransitionService transitions;
    private final IdempotencyGuard idempotency;

    public BookingController(BookingService booking, VisitTransitionService transitions, IdempotencyGuard idempotency) {
        this.booking = booking;
        this.transitions = transitions;
        this.idempotency = idempotency;
    }

    public record HoldBody(@NotNull UUID slotId, UUID priorVisitId, UUID patientId, UUID caseId, Integer minutes) {}

    @PostMapping("/holds")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public ResponseEntity<Object> hold(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody HoldBody body) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /holds", key, body.slotId(), body, () -> ResponseEntity
                .status(HttpStatus.CREATED)
                .body(booking.hold(actor, new BookingService.HoldRequest(body.slotId(), body.priorVisitId(),
                        body.patientId(), body.caseId(), body.minutes(), false))));
    }

    @GetMapping("/holds/{id}")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public BookingService.HoldView getHold(@PathVariable UUID id) {
        return booking.view(CurrentActor.require(), id);
    }

    @DeleteMapping("/holds/{id}")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public ResponseEntity<Object> release(@PathVariable UUID id,
                                          @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "DELETE /holds", key, id, null, () -> {
            booking.release(actor, id);
            return ResponseEntity.noContent().build();
        });
    }

    /** Why the patient comes; optional so that an older client keeps working. */
    public record ConfirmBody(@Size(max = 200) String purpose) {}

    @PostMapping("/holds/{id}/confirm")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public ResponseEntity<Object> confirm(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
                                          @Valid @RequestBody(required = false) ConfirmBody body) {
        Actor actor = CurrentActor.require();
        String purpose = body == null ? null : body.purpose();
        return idempotency.execute(actor, "POST /holds/confirm", key, id, body,
                () -> ResponseEntity.status(HttpStatus.CREATED).body(booking.confirm(actor, id, purpose)));
    }

    public record CancelBody(@NotBlank String reasonCode, Integer version) {}

    @PostMapping("/appointments/{id}/cancel")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public ResponseEntity<Object> cancel(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
                                         @Valid @RequestBody CancelBody body) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /appointments/cancel", key, id, body,
                () -> ResponseEntity.ok(booking.cancel(actor, id, body.reasonCode(), body.version())));
    }

    public record TransitionBody(@NotBlank String targetState, Integer version, String reasonCode) {}

    @PostMapping("/appointments/{id}/transition")
    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR')")
    public ResponseEntity<Object> transition(@PathVariable UUID id,
                                             @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                             @Valid @RequestBody TransitionBody body) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /appointments/transition", key, id, body,
                () -> ResponseEntity.ok(transitions.transition(actor, id, body.targetState(), body.version(),
                        body.reasonCode())));
    }
}
