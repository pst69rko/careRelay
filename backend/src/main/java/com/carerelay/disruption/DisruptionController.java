package com.carerelay.disruption;

import com.carerelay.common.idempotency.IdempotencyGuard;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Absences, disruption cases and (P1) replacement proposals (spec 15.1, "Disruptions and review"). */
@RestController
@RequestMapping("/api/v1")
public class DisruptionController {
    private final AbsenceService absences;
    private final CaseService cases;
    private final ProposalService proposals;
    private final IdempotencyGuard idempotency;

    public DisruptionController(AbsenceService absences, CaseService cases, ProposalService proposals,
                                IdempotencyGuard idempotency) {
        this.absences = absences;
        this.cases = cases;
        this.proposals = proposals;
        this.idempotency = idempotency;
    }

    public record AbsenceBody(@NotNull UUID doctorId, @NotNull OffsetDateTime from, @NotNull OffsetDateTime to,
                              @NotBlank String reasonCode, Integer scheduleVersion) {
        AbsenceService.AbsenceRequest toRequest() {
            return new AbsenceService.AbsenceRequest(doctorId, from, to, reasonCode);
        }
    }

    @PostMapping("/absences/preview")
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    public AbsenceService.Preview preview(@Valid @RequestBody AbsenceBody b) {
        return absences.preview(CurrentActor.require(), b.toRequest());
    }

    @PostMapping("/absences")
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    public ResponseEntity<Object> create(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody AbsenceBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /absences", key, b.doctorId(), b,
                () -> ResponseEntity.status(HttpStatus.CREATED).body(absences.create(actor, b.toRequest())));
    }

    @GetMapping("/absences")
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    public List<AbsenceService.AbsenceView> list(@RequestParam(required = false) UUID doctorId) {
        return absences.list(CurrentActor.require(), doctorId);
    }

    @PostMapping("/absences/{id}/lift")
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    public ResponseEntity<Object> lift(@PathVariable UUID id,
                                       @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /absences/lift", key, id, null,
                () -> ResponseEntity.ok(absences.lift(actor, id)));
    }

    @GetMapping("/cases")
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    public CaseService.CaseList cases(@RequestParam(required = false) String status,
                                      @RequestParam(required = false) UUID absenceId) {
        return cases.list(CurrentActor.require(), status, absenceId);
    }

    @GetMapping("/cases/{id}")
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    public CaseService.CaseView getCase(@PathVariable UUID id) {
        return cases.get(CurrentActor.require(), id);
    }

    public record CasePatchBody(String contactStatus, String nextAction, UUID ownerId, Integer version) {}

    @PatchMapping("/cases/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Object> patch(@PathVariable UUID id, @RequestBody CasePatchBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "PATCH /cases", null, id, b, () -> ResponseEntity.ok(cases.update(actor, id,
                new CaseService.CasePatch(b.contactStatus(), b.nextAction(), b.ownerId(), b.version()))));
    }

    public record ResolveBody(@NotBlank String resolution, String followUpOutcome, Integer version) {}

    @PostMapping("/cases/{id}/resolve")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Object> resolve(@PathVariable UUID id,
                                          @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                          @Valid @RequestBody ResolveBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /cases/resolve", key, id, b, () -> ResponseEntity.ok(
                cases.resolveByCancel(actor, id, b.resolution(), b.followUpOutcome(), b.version())));
    }

    // ---- P1 proposals -------------------------------------------------------------------------------------

    public record ProposalPreviewBody(UUID absenceId) {}

    @PostMapping("/cases/proposals/preview")
    @PreAuthorize("hasRole('ADMIN')")
    public List<ProposalService.Suggestion> proposalPreview(@RequestBody(required = false) ProposalPreviewBody b) {
        return proposals.preview(CurrentActor.require(), b == null ? null : b.absenceId());
    }

    public record ProposalSendBody(@NotNull List<ProposalService.SendItem> items) {}

    @PostMapping("/cases/proposals")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Object> proposalSend(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                               @Valid @RequestBody ProposalSendBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /cases/proposals", key, null, b,
                () -> ResponseEntity.ok(proposals.send(actor, b.items())));
    }

    @GetMapping("/proposals")
    @PreAuthorize("hasRole('PATIENT')")
    public List<ProposalService.ProposalView> myProposals() {
        return proposals.mine(CurrentActor.require());
    }

    @GetMapping("/proposals/{id}")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public ProposalService.ProposalView proposal(@PathVariable UUID id) {
        return proposals.get(CurrentActor.require(), id);
    }

    public record DecisionBody(@NotBlank String decision) {}

    @PostMapping("/proposals/{id}/reply")
    @PreAuthorize("hasRole('PATIENT')")
    public ResponseEntity<Object> proposalReply(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
                                                @Valid @RequestBody DecisionBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /proposals/reply", key, id, b,
                () -> ResponseEntity.ok(proposals.reply(actor, id, b.decision())));
    }
}
