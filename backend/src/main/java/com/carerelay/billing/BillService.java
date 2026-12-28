package com.carerelay.billing;

import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bills are records of what was charged and received; CareRelay moves no money. Payments are an append-only ledger and
 * the status is computed from it, so the two can never disagree. A wrong bill is cancelled with a reason, never edited.
 */
@Service
public class BillService {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final DecisionEventWriter audit;

    BillService(JdbcClient jdbc, ClinicTime time, DecisionEventWriter audit) {
        this.jdbc = jdbc;
        this.time = time;
        this.audit = audit;
    }

    public enum Status { UNPAID, PART_PAID, PAID, CANCELLED }

    public record Item(String description, int quantity, BigDecimal unitPrice) {}

    public record Payment(BigDecimal amount, String method, OffsetDateTime at) {}

    public record BillView(UUID id, String number, UUID patientId, String patientName, UUID visitId, String visitReference,
                           OffsetDateTime visitAt, String doctorName, Status status, BigDecimal total, BigDecimal paid,
                           BigDecimal due, OffsetDateTime createdAt, String cancelReason, List<Item> items,
                           List<Payment> payments) {}

    public List<BillView> list(Actor actor, UUID patientId, UUID visitId) {
        return load(actor, "(CAST(:patient AS uuid) IS NULL OR b.patient_id = :patient) "
                + "AND (CAST(:visit AS uuid) IS NULL OR b.visit_id = :visit)", patientId, visitId, null);
    }

    public BillView get(Actor actor, UUID id) {
        return load(actor, "b.id = :id", null, null, id).stream().findFirst().orElseThrow(ApiException::notFound);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BillView create(Actor actor, UUID visitId, List<Item> items) {
        record Visit(UUID patientId, String status) {}
        Visit v = jdbc.sql("SELECT patient_id, status FROM appointment WHERE id = ? AND clinic_id = ?")
                .params(visitId, actor.clinicId())
                .query((rs, n) -> new Visit(rs.getObject(1, UUID.class), rs.getString(2))).optional()
                .orElseThrow(ApiException::notFound);
        if (!List.of("BOOKED", "CHECKED_IN", "IN_PROGRESS", "COMPLETED").contains(v.status())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                    "This visit did not take place, so it cannot be billed.");
        }
        BigDecimal total = items.stream().map(i -> i.unitPrice().multiply(BigDecimal.valueOf(i.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.signum() == 0) throw ApiException.invalid("items", "the total must be more than zero");
        // the row lock on the clinic hands out numbers without gaps: a rolled-back bill gives its number back
        int number = jdbc.sql("UPDATE clinic SET last_bill_number = last_bill_number + 1 WHERE id = ? RETURNING last_bill_number")
                .param(actor.clinicId()).query(Integer.class).single();
        UUID id;
        try {
            id = jdbc.sql("""
                    INSERT INTO bill (clinic_id, patient_id, visit_id, number, total, created_by, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                    .params(actor.clinicId(), v.patientId(), visitId, number, total, actor.userId(),
                            Timestamp.from(time.now())).query(UUID.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.NAME_TAKEN,
                    "This visit already has a bill. Cancel that one first if it is wrong.");
        }
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            jdbc.sql("INSERT INTO bill_item (clinic_id, bill_id, position, description, quantity, unit_price) "
                    + "VALUES (?, ?, ?, ?, ?, ?)").params(actor.clinicId(), id, i + 1, item.description().trim(),
                    item.quantity(), item.unitPrice()).update();
        }
        event(actor, v.patientId(), id, "BILL_CREATED", null, Status.UNPAID, Map.of("total", total.toPlainString()));
        return get(actor, id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BillView pay(Actor actor, UUID id, BigDecimal amount, String method) {
        BillView b = lock(actor, id); // two payments at once queue up here, so together they cannot exceed the total
        if (amount.compareTo(b.due()) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.OVERPAID, "Only ₹" + b.due().toPlainString() + " is due.");
        }
        jdbc.sql("INSERT INTO bill_payment (clinic_id, bill_id, amount, method, received_by, received_at) "
                + "VALUES (?, ?, ?, ?, ?, ?)").params(actor.clinicId(), id, amount, method, actor.userId(),
                Timestamp.from(time.now())).update();
        BillView after = get(actor, id);
        event(actor, b.patientId(), id, "BILL_PAYMENT", b.status(), after.status(),
                Map.of("amount", amount.toPlainString(), "method", method));
        return after;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BillView cancel(Actor actor, UUID id, String reason) {
        BillView b = lock(actor, id);
        jdbc.sql("UPDATE bill SET cancelled_at = ?, cancelled_by = ?, cancel_reason = ? WHERE id = ?")
                .params(Timestamp.from(time.now()), actor.userId(), reason.trim(), id).update();
        event(actor, b.patientId(), id, "BILL_CANCELLED", b.status(), Status.CANCELLED, Map.of("reason", reason.trim()));
        return get(actor, id);
    }

    private BillView lock(Actor actor, UUID id) {
        jdbc.sql("SELECT id FROM bill WHERE id = ? AND clinic_id = ? FOR UPDATE").params(id, actor.clinicId())
                .query(UUID.class).optional().orElseThrow(ApiException::notFound);
        BillView b = get(actor, id);
        if (b.status() == Status.CANCELLED) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.BILL_CLOSED, "This bill was cancelled.");
        }
        return b;
    }

    private void event(Actor actor, UUID patientId, UUID id, String event, Status from, Status to, Map<String, ?> details) {
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), patientId, "BILL", id, event,
                from == null ? null : from.name(), to.name(), null, details));
    }

    private List<BillView> load(Actor actor, String filter, UUID patientId, UUID visitId, UUID id) {
        record Head(UUID id, int number, UUID patientId, String patient, UUID visitId, String reference, Instant start,
                    String doctor, BigDecimal total, Instant created, String cancelReason) {}
        List<Head> heads = jdbc.sql("""
                SELECT b.id, b.number, b.patient_id, p.display_name, b.visit_id, a.reference_code, a.start_at,
                  d.display_name, b.total, b.created_at, b.cancel_reason
                FROM bill b JOIN patient p ON p.id = b.patient_id JOIN appointment a ON a.id = b.visit_id
                JOIN doctor d ON d.id = a.doctor_id
                WHERE b.clinic_id = :clinic AND\s""" + filter + " ORDER BY b.number DESC LIMIT 200")
                .param("clinic", actor.clinicId()).param("patient", patientId).param("visit", visitId).param("id", id)
                .query((rs, n) -> new Head(rs.getObject(1, UUID.class), rs.getInt(2), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getObject(5, UUID.class), rs.getString(6), rs.getTimestamp(7).toInstant(),
                        rs.getString(8), rs.getBigDecimal(9), rs.getTimestamp(10).toInstant(), rs.getString(11))).list();
        if (heads.isEmpty()) return List.of();
        List<UUID> ids = heads.stream().map(Head::id).toList();
        Map<UUID, List<Item>> items = new java.util.HashMap<>();
        jdbc.sql("SELECT bill_id, description, quantity, unit_price FROM bill_item WHERE bill_id IN (:ids) "
                + "ORDER BY bill_id, position").param("ids", ids).query(rs -> {
            items.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                    .add(new Item(rs.getString(2), rs.getInt(3), rs.getBigDecimal(4)));
        });
        Map<UUID, List<Payment>> payments = new java.util.HashMap<>();
        jdbc.sql("SELECT bill_id, amount, method, received_at FROM bill_payment WHERE bill_id IN (:ids) "
                + "ORDER BY received_at, id").param("ids", ids).query(rs -> {
            payments.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                    .add(new Payment(rs.getBigDecimal(2), rs.getString(3), time.local(rs.getTimestamp(4).toInstant())));
        });
        return heads.stream().map(h -> {
            List<Payment> paidBy = payments.getOrDefault(h.id(), List.of());
            BigDecimal paid = paidBy.stream().map(Payment::amount).reduce(new BigDecimal("0.00"), BigDecimal::add);
            Status status = h.cancelReason() != null ? Status.CANCELLED : paid.signum() == 0 ? Status.UNPAID
                    : paid.compareTo(h.total()) < 0 ? Status.PART_PAID : Status.PAID;
            BigDecimal due = status == Status.CANCELLED ? new BigDecimal("0.00") : h.total().subtract(paid);
            return new BillView(h.id(), String.format("B-%04d", h.number()), h.patientId(), h.patient(), h.visitId(),
                    h.reference(), time.local(h.start()), h.doctor(), status, h.total(), paid, due,
                    time.local(h.created()), h.cancelReason(), items.getOrDefault(h.id(), List.of()), paidBy);
        }).toList();
    }
}
