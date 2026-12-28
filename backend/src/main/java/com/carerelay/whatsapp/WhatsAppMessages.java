package com.carerelay.whatsapp;

import com.carerelay.common.messaging.PatientMessenger;
import com.carerelay.common.outbox.OutboxWriter;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.delivery.DeliveryChannel;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Turns a business event into a queued WhatsApp message. Two entry points: the general notification channel
 * ({@link DeliveryChannel}) and the waiting list's port ({@link PatientMessenger}).
 *
 * <p>Nothing is sent here. The message row and its own WHATSAPP_SEND job are written in the caller's transaction, so a
 * retry of the send never repeats the inbox item, and a retry of the notification never repeats the send.
 */
@Component
class WhatsAppMessages implements DeliveryChannel, PatientMessenger {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH);

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final ClinicTime time;

    WhatsAppMessages(JdbcClient jdbc, OutboxWriter outbox, ClinicTime time) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.time = time;
    }

    private record Contact(UUID patientId, String number, boolean agreed) {}

    private static final String AGREED = "(whatsapp_number IS NOT NULL AND whatsapp_consent_at IS NOT NULL "
            + "AND whatsapp_opt_out_at IS NULL)";

    @Override
    public String name() {
        return "WHATSAPP";
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public boolean canReach(UUID patientId) {
        return jdbc.sql("SELECT " + AGREED + " FROM patient WHERE id = ?").param(patientId).query(Boolean.class).single();
    }

    @Override
    public void deliver(Message m) {
        Contact to = jdbc.sql("SELECT id, whatsapp_number, " + AGREED + " FROM patient WHERE user_id = ?")
                .param(m.recipientUserId())
                .query((rs, n) -> new Contact(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3)))
                .optional().orElse(null);
        if (to == null || to.number() == null) return; // a staff alert, or a patient who only uses the app
        if (!to.agreed()) {
            tellStaffInstead(m, to.patientId());
            return;
        }
        compose(m.kind(), m.aggregateId()).ifPresent(d -> queue(m.clinicId(), to, "WA:" + m.eventKey(), d));
    }

    @Override
    public void sendOffer(UUID clinicId, UUID patientId, UUID offerId) {
        queue(clinicId, contact(patientId), "WA:OFFER_CREATED:" + offerId, compose("OFFER_CREATED", offerId).orElseThrow());
    }

    /** A short answer to something the patient just wrote; allowed without a template inside the 24-hour window. */
    void reply(UUID clinicId, UUID patientId, String dedupeKey, String text) {
        queue(clinicId, contact(patientId), "WA:REPLY:" + dedupeKey, new Draft(null, List.of(), text, null, null, null));
    }

    private Contact contact(UUID patientId) {
        return jdbc.sql("SELECT id, whatsapp_number, " + AGREED + " FROM patient WHERE id = ?").param(patientId)
                .query((rs, n) -> new Contact(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3))).single();
    }

    /** Only messages that staff did not already pass on in person are worth a phone call. */
    private void tellStaffInstead(Message m, UUID patientId) {
        if (!List.of("VISIT_REMINDER", "PROPOSAL_CREATED").contains(m.kind())) return;
        jdbc.sql("INSERT INTO call_task (clinic_id, kind, patient_id, due_at, note) VALUES (?, 'MESSAGE_FAILED', ?, ?, ?)")
                .params(m.clinicId(), patientId, Timestamp.from(time.now()),
                        "No WhatsApp messages agreed. Please tell them: " + m.body()).update();
    }

    // ---- composing ------------------------------------------------------------------------------------------

    private record Draft(MessageTemplate template, List<String> params, String body, UUID visitId, UUID offerId,
                         UUID proposalId) {}

    private record Facts(String clinic, String doctor, Instant start, String place, String reference, Instant until,
                         UUID visitId) {}

    private Optional<Draft> compose(String kind, UUID id) {
        return switch (kind) {
            case "BOOKING_CONFIRMED" -> withPlace(MessageTemplate.VISIT_BOOKED, visit(id));
            case "BOOKING_MOVED" -> withPlace(MessageTemplate.VISIT_MOVED, visit(id));
            case "VISIT_REMINDER" -> withPlace(MessageTemplate.VISIT_REMINDER, visit(id));
            case "VISIT_COMPLETED" -> {
                Facts f = visit(id);
                yield visitDraft(MessageTemplate.VISIT_COMPLETED, List.of(f.clinic(), f.doctor()), f);
            }
            case "BOOKING_CANCELLED" -> cancelled(visit(id));
            case "CASE_RESOLVED" -> cancelled(visit(jdbc.sql("SELECT source_visit_id FROM disruption_case WHERE id = ?")
                    .param(id).query(UUID.class).single()));
            case "VISIT_DISRUPTED" -> {
                Facts f = visit(id);
                yield visitDraft(MessageTemplate.VISIT_NEEDS_NEW_TIME, List.of(f.clinic(), f.doctor(), when(f.start())), f);
            }
            case "OFFER_CREATED" -> {
                Facts f = offer(id);
                yield offerDraft(MessageTemplate.TIME_OFFERED,
                        List.of(f.clinic(), f.doctor(), when(f.start()), when(f.until())), id);
            }
            case "OFFER_CLOSED" -> {
                Facts f = offer(id);
                yield offerDraft(MessageTemplate.OFFER_ENDED, List.of(f.clinic(), f.doctor(), when(f.start())), id);
            }
            case "PROPOSAL_CREATED" -> {
                Facts f = proposal(id);
                List<String> p = List.of(f.clinic(), f.doctor(), when(f.start()), when(f.until()));
                MessageTemplate t = MessageTemplate.NEW_TIME_SUGGESTED;
                yield Optional.of(new Draft(t, p, t.render(p), f.visitId(), null, id));
            }
            default -> Optional.empty();
        };
    }

    private Optional<Draft> withPlace(MessageTemplate t, Facts f) {
        return visitDraft(t, List.of(f.clinic(), f.doctor(), when(f.start()), f.place(), f.reference()), f);
    }

    private Optional<Draft> cancelled(Facts f) {
        return visitDraft(MessageTemplate.VISIT_CANCELLED, List.of(f.clinic(), f.doctor(), when(f.start()), f.reference()), f);
    }

    private static Optional<Draft> visitDraft(MessageTemplate t, List<String> params, Facts f) {
        return Optional.of(new Draft(t, params, t.render(params), f.visitId(), null, null));
    }

    private static Optional<Draft> offerDraft(MessageTemplate t, List<String> params, UUID offerId) {
        return Optional.of(new Draft(t, params, t.render(params), null, offerId, null));
    }

    private String when(Instant at) {
        return WHEN.format(ZonedDateTime.ofInstant(at, time.zone()));
    }

    private Facts visit(UUID id) {
        return facts("""
                SELECT c.name, d.display_name, a.start_at, l.name, a.reference_code, a.end_at, a.id
                FROM appointment a JOIN clinic c ON c.id = a.clinic_id JOIN doctor d ON d.id = a.doctor_id
                JOIN slot s ON s.id = a.slot_id JOIN location l ON l.id = s.location_id WHERE a.id = ?""", id);
    }

    private Facts offer(UUID id) {
        return facts("""
                SELECT c.name, d.display_name, s.start_at, l.name, NULL, o.expires_at, NULL
                FROM offer o JOIN clinic c ON c.id = o.clinic_id JOIN vacancy v ON v.id = o.vacancy_id
                JOIN slot s ON s.id = v.slot_id JOIN doctor d ON d.id = s.doctor_id
                JOIN location l ON l.id = s.location_id WHERE o.id = ?""", id);
    }

    private Facts proposal(UUID id) {
        return facts("""
                SELECT c.name, d.display_name, s.start_at, l.name, NULL, r.expires_at, r.prior_visit_id
                FROM reservation r JOIN clinic c ON c.id = r.clinic_id JOIN slot s ON s.id = r.slot_id
                JOIN doctor d ON d.id = s.doctor_id JOIN location l ON l.id = s.location_id WHERE r.id = ?""", id);
    }

    private Facts facts(String sql, UUID id) {
        return jdbc.sql(sql).param(id).query((rs, n) -> new Facts(rs.getString(1), rs.getString(2),
                rs.getTimestamp(3).toInstant(), rs.getString(4), rs.getString(5), rs.getTimestamp(6).toInstant(),
                rs.getObject(7) == null ? null : UUID.fromString(rs.getString(7)))).single();
    }

    private void queue(UUID clinicId, Contact to, String dedupeKey, Draft d) {
        Timestamp now = Timestamp.from(time.now());
        Optional<UUID> id = jdbc.sql("""
                INSERT INTO whatsapp_message (clinic_id, patient_id, to_number, template, params, body, buttons, dedupe_key,
                  visit_id, offer_id, proposal_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (dedupe_key) DO NOTHING RETURNING id""")
                .params(clinicId, to.patientId(), to.number(), d.template() == null ? null : d.template().name(),
                        d.params().toArray(String[]::new), d.body(),
                        d.template() == null ? new String[0]
                                : d.template().buttons.stream().map(Enum::name).toArray(String[]::new),
                        dedupeKey, d.visitId(), d.offerId(), d.proposalId(), now, now)
                .query(UUID.class).optional();
        id.ifPresent(m -> outbox.enqueue(OutboxWriter.Job.now(clinicId, "WHATSAPP_SEND", "WHATSAPP_MESSAGE", m,
                "WHATSAPP_SEND:" + m, Map.of("offer", d.offerId() != null && !d.template().buttons.isEmpty()))));
    }
}
