package com.carerelay.whatsapp;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.inbox.InboxWriter;
import com.carerelay.common.messaging.PhoneNumber;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.Role;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.disruption.ProposalService;
import com.carerelay.waitlist.OfferService;
import com.carerelay.waitlist.WaitlistService;
import com.carerelay.whatsapp.MessageTemplate.Button;
import java.sql.Timestamp;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Acts on what a patient sent back. The webhook and the simulated phone both end here.
 *
 * <p><b>Idempotent consumer:</b> the provider may deliver a message twice, so its id is inserted first, in the same
 * transaction as the action; the second delivery finds the row and does nothing.
 *
 * <p><b>Who is speaking:</b> a tap counts only if it comes from the number the message was sent to. The reply then runs
 * as that patient through the same services as the app, so every deadline, lock and ownership check applies.
 */
@Component
class InboundProcessor {
    /** @param button the payload we put on the button ("messageId:ACCEPT"), or null for typed text */
    record Inbound(String providerId, PhoneNumber from, String button, String text) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ClinicTime time;
    private final OfferService offers;
    private final ProposalService proposals;
    private final WaitlistService waitlist;
    private final WhatsAppMessages messages;
    private final InboxWriter inbox;

    InboundProcessor(JdbcClient jdbc, TransactionTemplate tx, ClinicTime time, OfferService offers,
                     ProposalService proposals, WaitlistService waitlist, WhatsAppMessages messages, InboxWriter inbox) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.time = time;
        this.offers = offers;
        this.proposals = proposals;
        this.waitlist = waitlist;
        this.messages = messages;
        this.inbox = inbox;
    }

    private record Sent(UUID id, UUID clinicId, UUID patientId, UUID userId, String alias, String number, UUID offerId,
                        UUID proposalId, boolean clinicActive) {
        Actor asPatient() {
            return new Actor(userId, clinicId, Role.PATIENT, alias, patientId, null);
        }
    }

    /** @return the recorded outcome, or "DUPLICATE" */
    String process(Inbound in) {
        for (int attempt = 0; ; attempt++) {
            try {
                return in.button() != null ? tap(in) : inTransaction(in, null, null, () -> text(in));
            } catch (PessimisticLockingFailureException e) {
                if (attempt >= 2) throw e;
            }
        }
    }

    // ---- button taps ------------------------------------------------------------------------------------------

    private String tap(Inbound in) {
        String[] parts = in.button().split(":");
        Sent m = parts.length == 2 ? find(parts[0]) : null;
        if (m == null || !m.number().equals(in.from().value())) {
            return inTransaction(in, null, null, () -> "IGNORED_UNKNOWN_BUTTON");
        }
        if (!m.clinicActive()) return inTransaction(in, m, null, () -> "IGNORED_CLINIC_SUSPENDED");
        Button button;
        try {
            button = Button.valueOf(parts[1]);
        } catch (IllegalArgumentException e) {
            return inTransaction(in, null, null, () -> "IGNORED_UNKNOWN_BUTTON");
        }
        try {
            return inTransaction(in, m, button, () -> act(m, button, in));
        } catch (ApiException e) {
            // the action rolled back together with the claim, so record the outcome and explain it to the patient
            return inTransaction(in, m, button, () -> {
                messages.reply(m.clinicId(), m.patientId(), in.providerId(), explain(m, e));
                return "REFUSED_" + e.code();
            });
        }
    }

    private String act(Sent m, Button button, Inbound in) {
        if (m.offerId() != null) {
            offers.reply(m.asPatient(), m.offerId(), button == Button.ACCEPT ? "ACCEPT" : "DECLINE", null, null);
            if (button != Button.ACCEPT) {
                messages.reply(m.clinicId(), m.patientId(), in.providerId(),
                        "Thank you for telling us. You are still on the waiting list, and any visit you have is unchanged.");
            }
            return button == Button.ACCEPT ? "OFFER_ACCEPTED" : "OFFER_DECLINED";
        }
        if (m.proposalId() != null) {
            proposals.reply(m.asPatient(), m.proposalId(), button == Button.ACCEPT ? "ACCEPT" : "DECLINE");
            if (button == Button.ACCEPT) return "PROPOSAL_ACCEPTED";
            jdbc.sql("INSERT INTO call_task (clinic_id, kind, patient_id, due_at, note) VALUES (?, 'CALL_BACK', ?, ?, ?)")
                    .params(m.clinicId(), m.patientId(), Timestamp.from(time.now()),
                            "Asked for a call about a new time for their visit").update();
            messages.reply(m.clinicId(), m.patientId(), in.providerId(), "Thank you. The clinic will call you.");
            return "CALL_REQUESTED";
        }
        return "IGNORED_UNKNOWN_BUTTON";
    }

    private String explain(Sent m, ApiException e) {
        if (e.code() == ErrorCode.OFFER_CLOSED && m.offerId() != null && "ACCEPTED".equals(jdbc.sql(
                "SELECT status FROM offer WHERE id = ?").param(m.offerId()).query(String.class).single())) {
            return "You already accepted this time. Your visit is booked.";
        }
        if (m.offerId() != null) {
            return "Sorry, this time has gone. You are still on the waiting list, and any visit you have is unchanged.";
        }
        return "Sorry, this time is no longer held for you. The clinic will contact you.";
    }

    private Sent find(String messageId) {
        UUID id;
        try {
            id = UUID.fromString(messageId);
        } catch (IllegalArgumentException e) {
            return null;
        }
        return jdbc.sql("""
                SELECT m.id, m.clinic_id, m.patient_id, p.user_id, p.alias, m.to_number, m.offer_id, m.proposal_id,
                  c.status = 'ACTIVE'
                FROM whatsapp_message m JOIN patient p ON p.id = m.patient_id JOIN clinic c ON c.id = m.clinic_id
                WHERE m.id = ? AND cardinality(m.buttons) > 0""").param(id)
                .query((rs, n) -> new Sent(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6),
                        rs.getObject(7, UUID.class), rs.getObject(8, UUID.class), rs.getBoolean(9)))
                .optional().orElse(null);
    }

    // ---- typed text -------------------------------------------------------------------------------------------

    /** STOP and START apply to the number, for every clinic, because one CareRelay number writes for all of them. */
    private String text(Inbound in) {
        String word = in.text() == null ? "" : in.text().trim().toUpperCase(Locale.ROOT);
        record Who(UUID patientId, UUID clinicId, String name) {}
        List<Who> known = jdbc.sql("""
                SELECT p.id, p.clinic_id, p.display_name FROM patient p WHERE p.whatsapp_number = ?
                ORDER BY (SELECT max(m.created_at) FROM whatsapp_message m WHERE m.patient_id = p.id) DESC NULLS LAST, p.id""")
                .param(in.from().value())
                .query((rs, n) -> new Who(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3)))
                .list();
        if (known.isEmpty()) return "IGNORED_UNKNOWN_NUMBER";
        Who last = known.getFirst(); // the patient we wrote to most recently
        attribute(in, last.clinicId(), last.patientId());
        if (word.equals("STOP")) {
            jdbc.sql("UPDATE patient SET whatsapp_opt_out_at = ? WHERE whatsapp_number = ? AND whatsapp_opt_out_at IS NULL")
                    .params(Timestamp.from(time.now()), in.from().value()).update();
            known.forEach(k -> waitlist.switchToCalls(k.patientId()));
            messages.reply(last.clinicId(), last.patientId(), in.providerId(),
                    "You will get no more messages from us. Your visits are unchanged. Send START to get messages again.");
            return "OPTED_OUT";
        }
        if (word.equals("START")) {
            jdbc.sql("UPDATE patient SET whatsapp_opt_out_at = NULL WHERE whatsapp_number = ?")
                    .param(in.from().value()).update();
            messages.reply(last.clinicId(), last.patientId(), in.providerId(), "You will get messages about your visits again.");
            return "OPTED_IN";
        }
        inbox.staffAlert(last.clinicId(), "WA_TEXT:" + in.providerId(), "WhatsApp from " + last.name(),
                in.text() == null ? "(no text)" : in.text().substring(0, Math.min(300, in.text().length())),
                "/admin/patients/" + last.patientId());
        return "PASSED_TO_STAFF";
    }

    // ---- the claim --------------------------------------------------------------------------------------------

    private String inTransaction(Inbound in, Sent m, Button button, Supplier<String> action) {
        return tx.execute(s -> {
            int claimed = jdbc.sql("""
                    INSERT INTO whatsapp_inbound (provider_id, from_number, body, button, message_id, clinic_id, patient_id,
                      outcome, received_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'PROCESSING', ?) ON CONFLICT DO NOTHING""")
                    .params(in.providerId(), in.from().value(), button == null ? in.text() : button.label,
                            button == null ? null : button.name(), m == null ? null : m.id(),
                            m == null ? null : m.clinicId(), m == null ? null : m.patientId(),
                            Timestamp.from(time.now())).update();
            if (claimed == 0) return "DUPLICATE";
            String outcome = action.get();
            jdbc.sql("UPDATE whatsapp_inbound SET outcome = ? WHERE provider_id = ?").params(outcome, in.providerId()).update();
            return outcome;
        });
    }

    private void attribute(Inbound in, UUID clinicId, UUID patientId) {
        jdbc.sql("UPDATE whatsapp_inbound SET clinic_id = ?, patient_id = ? WHERE provider_id = ?")
                .params(clinicId, patientId, in.providerId()).update();
    }
}
