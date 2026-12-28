package com.carerelay.patients;

import com.carerelay.booking.BookingService;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.idempotency.IdempotencyGuard;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import com.carerelay.patients.PatientService.NewPatient;
import com.carerelay.patients.PatientService.PatientRecord;
import com.carerelay.patients.PatientService.PatientRow;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class PatientController {
    private final PatientService patients;
    private final BookingService booking;
    private final IdempotencyGuard idempotency;

    PatientController(PatientService patients, BookingService booking, IdempotencyGuard idempotency) {
        this.patients = patients;
        this.booking = booking;
        this.idempotency = idempotency;
    }

    public record PatientBody(@NotBlank @Size(max = 100) String fullName, @NotBlank String whatsappNumber,
                              boolean consent) {
        NewPatient toNew() {
            return new NewPatient(fullName, whatsappNumber, consent);
        }
    }

    @GetMapping("/admin/patients")
    @PreAuthorize("hasRole('ADMIN')")
    List<PatientRow> find(@RequestParam(required = false) String q) {
        return patients.find(CurrentActor.require(), q);
    }

    @PostMapping("/admin/patients")
    @PreAuthorize("hasRole('ADMIN')")
    PatientRow add(@Valid @RequestBody PatientBody body) {
        return patients.add(CurrentActor.require(), body.toNew());
    }

    @PutMapping("/admin/patients/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    PatientRow update(@PathVariable UUID id, @Valid @RequestBody PatientBody body) {
        return patients.update(CurrentActor.require(), id, body.toNew());
    }

    @GetMapping("/patients/{id}/record")
    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR')")
    PatientRecord record(@PathVariable UUID id) {
        return patients.record(CurrentActor.require(), id);
    }

    /** Either a known patient or a new one. */
    public record BookBody(@NotNull UUID slotId, UUID patientId, @Valid PatientBody patient,
                           @NotBlank(message = "say why the patient is coming") @Size(max = 200) String purpose) {}

    /**
     * The hospital administrator books for a patient: patient record, hold and visit in one commit. If the time was
     * taken a moment ago, nothing is kept and the answer is 409.
     */
    @PostMapping("/admin/bookings")
    @PreAuthorize("hasRole('ADMIN')")
    ResponseEntity<Object> book(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody BookBody body) {
        Actor actor = CurrentActor.require();
        if ((body.patientId() == null) == (body.patient() == null)) {
            throw ApiException.invalid("patientId", "give a known patient or the details of a new one");
        }
        return idempotency.execute(actor, "POST /admin/bookings", key, body.slotId(), body, () -> {
            PatientRow p = body.patientId() == null ? patients.add(actor, body.patient().toNew())
                    : patients.get(actor, body.patientId());
            if (p.whatsappNumber() == null) {
                throw ApiException.invalid("whatsappNumber", "add this patient's WhatsApp number first");
            }
            var hold = booking.hold(actor, new BookingService.HoldRequest(body.slotId(), null, p.id(), null));
            return ResponseEntity.status(HttpStatus.CREATED).body(booking.confirm(actor, hold.holdId(), body.purpose()));
        });
    }
}
