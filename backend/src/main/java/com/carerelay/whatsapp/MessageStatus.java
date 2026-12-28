package com.carerelay.whatsapp;

import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.OfferService;
import java.sql.Timestamp;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The life of one outgoing message, and what the clinic does when it cannot be delivered. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class MessageStatus {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final OfferService offers;
    private final DecisionEventWriter audit;

    MessageStatus(JdbcClient jdbc, ClinicTime time, OfferService offers, DecisionEventWriter audit) {
        this.jdbc = jdbc;
        this.time = time;
        this.offers = offers;
        this.audit = audit;
    }

    void accepted(UUID id, String providerId, boolean delivered) {
        Timestamp now = Timestamp.from(time.now());
        jdbc.sql("UPDATE whatsapp_message SET status = ?, provider_id = ?, sent_at = ?, updated_at = ? WHERE id = ?")
                .params(delivered ? "DELIVERED" : "SENT", providerId, now, now, id).update();
        event(id, "MESSAGE_SENT", "SENT");
    }

    void skipped(UUID id) {
        jdbc.sql("UPDATE whatsapp_message SET status = 'SKIPPED', updated_at = ? WHERE id = ?")
                .params(Timestamp.from(time.now()), id).update();
    }

    /** Receipts can arrive twice or out of order, so a status only ever moves forward. */
    void receipt(String providerId, String receipt, String error) {
        record Row(UUID id, String status) {}
        Row m = jdbc.sql("SELECT id, status FROM whatsapp_message WHERE provider_id = ? FOR UPDATE").param(providerId)
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getString(2))).optional().orElse(null);
        if (m == null) return;
        if ("FAILED".equals(receipt)) {
            if ("SENT".equals(m.status())) failed(m.id(), error);
        } else if (rank(receipt) > rank(m.status())) {
            jdbc.sql("UPDATE whatsapp_message SET status = ?, updated_at = ? WHERE id = ?")
                    .params(receipt, Timestamp.from(time.now()), m.id()).update();
        }
    }

    private static int rank(String status) {
        return switch (status) {
            case "SENT" -> 1;
            case "DELIVERED" -> 2;
            case "READ" -> 3;
            case "FAILED" -> 4;
            default -> 0;
        };
    }

    void failed(UUID id, String reason) {
        record Row(UUID clinicId, UUID patientId, String template, String body, UUID offerId) {}
        Row m = jdbc.sql("""
                UPDATE whatsapp_message SET status = 'FAILED', error = ?, updated_at = ?
                WHERE id = ? AND status IN ('QUEUED','SENT') RETURNING clinic_id, patient_id, template, body, offer_id""")
                .params(reason, Timestamp.from(time.now()), id)
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getObject(5, UUID.class))).optional().orElse(null);
        if (m == null) return;
        event(id, "MESSAGE_FAILED", "FAILED");
        if (MessageTemplate.TIME_OFFERED.name().equals(m.template())) {
            offers.deliveryFailed(m.offerId()); // the next patient is asked at once
        } else if (m.template() != null && !MessageTemplate.OFFER_ENDED.name().equals(m.template())) {
            jdbc.sql("""
                    INSERT INTO call_task (clinic_id, kind, patient_id, due_at, whatsapp_message_id, note)
                    VALUES (?, 'MESSAGE_FAILED', ?, ?, ?, ?) ON CONFLICT (whatsapp_message_id) DO NOTHING""")
                    .params(m.clinicId(), m.patientId(), Timestamp.from(time.now()), id,
                            reason + ". Please tell them: " + m.body()).update();
        }
    }

    private void event(UUID id, String event, String to) {
        record Who(UUID clinic, UUID patient) {}
        Who w = jdbc.sql("SELECT clinic_id, patient_id FROM whatsapp_message WHERE id = ?").param(id)
                .query((rs, n) -> new Who(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).single();
        audit.write(new DecisionEventWriter.Event(w.clinic(), null, w.patient(), "WHATSAPP_MESSAGE", id, event,
                "QUEUED", to, null, Map.of()));
    }
}
