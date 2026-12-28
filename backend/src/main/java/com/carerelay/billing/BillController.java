package com.carerelay.billing;

import com.carerelay.billing.BillService.BillView;
import com.carerelay.common.idempotency.IdempotencyGuard;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/bills")
@PreAuthorize("hasRole('ADMIN')")
class BillController {
    private final BillService bills;
    private final IdempotencyGuard idempotency;

    BillController(BillService bills, IdempotencyGuard idempotency) {
        this.bills = bills;
        this.idempotency = idempotency;
    }

    public record ItemBody(@NotBlank @Size(max = 120) String description, @Min(1) @Max(999) int quantity,
                           @NotNull @DecimalMin("0") @Digits(integer = 7, fraction = 2) BigDecimal unitPrice) {}

    public record BillBody(@NotNull UUID visitId, @NotEmpty @Size(max = 30) List<@Valid ItemBody> items) {}

    public record PaymentBody(@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
                              @NotNull @Pattern(regexp = "CASH|UPI|CARD|OTHER") String method) {}

    public record CancelBody(@NotBlank @Size(max = 200) String reason) {}

    @GetMapping
    List<BillView> list(@RequestParam(required = false) UUID patientId, @RequestParam(required = false) UUID visitId) {
        return bills.list(CurrentActor.require(), patientId, visitId);
    }

    @PostMapping
    ResponseEntity<Object> create(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody BillBody b) {
        Actor actor = CurrentActor.require();
        var items = b.items().stream().map(i -> new BillService.Item(i.description(), i.quantity(), i.unitPrice())).toList();
        return idempotency.execute(actor, "POST /admin/bills", key, b.visitId(), b,
                () -> ResponseEntity.status(HttpStatus.CREATED).body(bills.create(actor, b.visitId(), items)));
    }

    /** The key matters most here: a double click must not record the money twice. */
    @PostMapping("/{id}/payments")
    ResponseEntity<Object> pay(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
                               @Valid @RequestBody PaymentBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /admin/bills/payments", key, id, b,
                () -> ResponseEntity.ok(bills.pay(actor, id, b.amount(), b.method())));
    }

    @PostMapping("/{id}/cancel")
    ResponseEntity<Object> cancel(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
                                  @Valid @RequestBody CancelBody b) {
        Actor actor = CurrentActor.require();
        return idempotency.execute(actor, "POST /admin/bills/cancel", key, id, b,
                () -> ResponseEntity.ok(bills.cancel(actor, id, b.reason())));
    }
}
