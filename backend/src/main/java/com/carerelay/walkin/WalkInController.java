package com.carerelay.walkin;

import com.carerelay.common.idempotency.IdempotencyGuard;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/walkins")
@PreAuthorize("hasRole('ADMIN')")
public class WalkInController {
    private final WalkInService walkins;
    private final IdempotencyGuard idempotency;

    public WalkInController(WalkInService walkins, IdempotencyGuard idempotency) {
        this.walkins = walkins;
        this.idempotency = idempotency;
    }

    @GetMapping
    public WalkInService.Queue list() {
        return walkins.list(CurrentActor.require());
    }

    public record AddBody(String alias, UUID patientId, UUID doctorId, @Size(max = 200) String note) {}

    @PostMapping
    public ResponseEntity<Object> add(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                      @Valid @RequestBody AddBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /admin/walkins", key, null, b,
                () -> ResponseEntity.status(HttpStatus.CREATED).body(walkins.add(actor, b.alias(), b.patientId(),
                        b.doctorId(), b.note())));
    }

    public record AssignBody(@NotNull UUID slotId) {}

    @PostMapping("/{id}/assign")
    public ResponseEntity<Object> assign(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
                                         @Valid @RequestBody AssignBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /admin/walkins/assign", key, id, b,
                () -> ResponseEntity.ok(walkins.assign(actor, id, b.slotId())));
    }

    @PostMapping("/{id}/leave")
    public ResponseEntity<Object> leave(@PathVariable UUID id) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /admin/walkins/leave", null, id, null,
                () -> ResponseEntity.ok(walkins.leave(actor, id)));
    }
}
