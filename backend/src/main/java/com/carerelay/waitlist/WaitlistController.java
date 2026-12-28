package com.carerelay.waitlist;

import com.carerelay.common.idempotency.IdempotencyGuard;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Waiting list, offers, staff tasks and the review queue (spec 15.1, "Waitlist and offers"). */
@RestController
@RequestMapping("/api/v1")
public class WaitlistController {
    private final WaitlistService waitlist;
    private final OfferService offers;
    private final CallTaskService tasks;
    private final VacancyService vacancies;
    private final StaffRefillService refill;
    private final IdempotencyGuard idempotency;

    public WaitlistController(WaitlistService waitlist, OfferService offers, CallTaskService tasks,
                              VacancyService vacancies, StaffRefillService refill, IdempotencyGuard idempotency) {
        this.waitlist = waitlist;
        this.offers = offers;
        this.tasks = tasks;
        this.vacancies = vacancies;
        this.refill = refill;
        this.idempotency = idempotency;
    }

    // ---- entries ------------------------------------------------------------------------------------------

    public record DateRange(@NotNull LocalDate from, @NotNull LocalDate to) {}

    public record JoinBody(UUID doctorId, @NotNull @Valid DateRange dateRange,
                           List<WaitlistService.Window> localWindows, Integer noticeMinutes, String channel,
                           UUID originalVisitId, UUID patientId, @Size(max = 200) String purpose) {}

    @PostMapping("/waitlist")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public ResponseEntity<Object> join(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                       @Valid @RequestBody JoinBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /waitlist", key, b.doctorId(), b, () -> ResponseEntity
                .status(HttpStatus.CREATED).body(waitlist.join(actor, new WaitlistService.JoinRequest(b.doctorId(),
                        b.dateRange().from(), b.dateRange().to(), b.localWindows(), b.noticeMinutes(), b.channel(),
                        b.originalVisitId(), b.patientId(), b.purpose()))));
    }

    @GetMapping("/waitlist")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public List<WaitlistService.EntryView> list(@RequestParam(required = false) UUID patientId) {
        return waitlist.list(CurrentActor.require(), patientId);
    }

    @GetMapping("/waitlist/{id}")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public WaitlistService.EntryView get(@PathVariable UUID id) {
        return waitlist.get(CurrentActor.require(), id);
    }

    public record PatchBody(@Valid DateRange dateRange, List<WaitlistService.Window> localWindows,
                            Integer noticeMinutes, String channel, Boolean optedIn, Integer version) {}

    @PatchMapping("/waitlist/{id}")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public ResponseEntity<Object> update(@PathVariable UUID id, @RequestBody PatchBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "PATCH /waitlist", null, id, b, () -> ResponseEntity.ok(
                waitlist.update(actor, id, new WaitlistService.PatchRequest(
                        b.dateRange() == null ? null : b.dateRange().from(),
                        b.dateRange() == null ? null : b.dateRange().to(), b.localWindows(), b.noticeMinutes(),
                        b.channel(), b.optedIn(), b.version()))));
    }

    @DeleteMapping("/waitlist/{id}")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public ResponseEntity<Object> withdraw(@PathVariable UUID id) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "DELETE /waitlist", null, id, null, () -> {
            waitlist.withdraw(actor, id);
            return ResponseEntity.noContent().build();
        });
    }

    // ---- offers -------------------------------------------------------------------------------------------

    @GetMapping("/offers")
    @PreAuthorize("hasRole('PATIENT')")
    public List<OfferService.OfferView> offers() {
        return offers.list(CurrentActor.require());
    }

    @GetMapping("/offers/{id}")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public OfferService.OfferView offer(@PathVariable UUID id) {
        return offers.get(CurrentActor.require(), id);
    }

    public record ReplyBody(@NotBlank String decision, Integer version, String callOutcome) {}

    @PostMapping("/offers/{id}/reply")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public ResponseEntity<Object> reply(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
                                        @Valid @RequestBody ReplyBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /offers/reply", key, id, b,
                () -> ResponseEntity.ok(offers.reply(actor, id, b.decision(), b.version(), b.callOutcome())));
    }

    // ---- staff tasks and review queue ---------------------------------------------------------------------

    @GetMapping("/admin/tasks")
    @PreAuthorize("hasRole('ADMIN')")
    public CallTaskService.TaskList tasks(@RequestParam(required = false) String status) {
        return tasks.list(CurrentActor.require(), status);
    }

    public record OutcomeBody(@NotBlank String outcome, String note) {}

    @PostMapping("/admin/tasks/{id}/outcome")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Object> outcome(@PathVariable UUID id,
                                          @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                          @Valid @RequestBody OutcomeBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /admin/tasks/outcome", key, id, b,
                () -> ResponseEntity.ok(tasks.recordOutcome(actor, id, b.outcome())));
    }

    @GetMapping("/admin/vacancies")
    @PreAuthorize("hasRole('ADMIN')")
    public VacancyService.VacancyList vacancies(@RequestParam(required = false) String status) {
        return vacancies.list(CurrentActor.require(), status);
    }

    // ---- a cancelled time: the administrator chooses who to ask ---------------------------------------------

    @GetMapping("/admin/vacancies/{id}/candidates")
    @PreAuthorize("hasRole('ADMIN')")
    public StaffRefillService.Refill candidates(@PathVariable UUID id) {
        return refill.candidates(CurrentActor.require(), id);
    }

    public record AskBody(@NotNull UUID waitEntryId) {}

    @PostMapping("/admin/vacancies/{id}/ask")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Object> ask(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
                                      @Valid @RequestBody AskBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /admin/vacancies/ask", key, id, b,
                () -> ResponseEntity.ok(refill.ask(actor, id, b.waitEntryId())));
    }

    @PostMapping("/admin/offers/{id}/take-back")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Object> takeBack(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /admin/offers/take-back", key, id, null, () -> {
            offers.takeBack(actor, id);
            return ResponseEntity.noContent().build();
        });
    }

    public record ReleaseBody(@NotBlank String target) {}

    @PostMapping("/admin/vacancies/{id}/release")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Object> release(@PathVariable UUID id,
                                          @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                          @Valid @RequestBody ReleaseBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /admin/vacancies/release", key, id, b,
                () -> ResponseEntity.ok(vacancies.release(actor, id, b.target())));
    }
}
