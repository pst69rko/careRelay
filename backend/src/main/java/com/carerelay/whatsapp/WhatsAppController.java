package com.carerelay.whatsapp;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.messaging.PhoneNumber;
import com.carerelay.common.messaging.WhatsAppProperties;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import com.carerelay.common.time.ClinicTime;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The clinic's WhatsApp conversations and, in simulated mode, the patient's side of them. */
@RestController
@RequestMapping("/api/v1/admin/whatsapp")
@PreAuthorize("hasRole('ADMIN')")
class WhatsAppController {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final WhatsAppProperties props;
    private final InboundProcessor inbound;

    WhatsAppController(JdbcClient jdbc, ClinicTime time, WhatsAppProperties props, InboundProcessor inbound) {
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
        this.inbound = inbound;
    }

    public record Chat(UUID patientId, String patientName, String number, String lastText, OffsetDateTime lastAt,
                       boolean optedOut) {}

    public record Chats(boolean simulated, List<Chat> items) {}

    /** One chat per patient, newest first. */
    @GetMapping("/chats")
    Chats chats() {
        List<Chat> items = jdbc.sql("""
                SELECT p.id, p.display_name, p.whatsapp_number, m.body, m.created_at, p.whatsapp_opt_out_at IS NOT NULL
                FROM patient p JOIN LATERAL (SELECT body, created_at FROM whatsapp_message x
                  WHERE x.patient_id = p.id ORDER BY created_at DESC LIMIT 1) m ON true
                WHERE p.clinic_id = ? AND p.whatsapp_number IS NOT NULL ORDER BY m.created_at DESC LIMIT 100""")
                .param(CurrentActor.require().clinicId())
                .query((rs, n) -> new Chat(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        time.local(rs.getTimestamp(5).toInstant()), rs.getBoolean(6))).list();
        return new Chats(simulated(), items);
    }

    public record Bubble(UUID id, boolean fromPatient, String text, OffsetDateTime at, String status, String error,
                         List<String> buttons, String answered) {}

    @GetMapping("/chats/{patientId}")
    List<Bubble> chat(@PathVariable UUID patientId) {
        return jdbc.sql("""
                SELECT * FROM (
                  SELECT m.id, false, m.body, m.created_at AS at, m.status, m.error, m.buttons,
                    (SELECT i.button FROM whatsapp_inbound i WHERE i.message_id = m.id ORDER BY i.received_at LIMIT 1), 0 AS o
                  FROM whatsapp_message m WHERE m.clinic_id = :clinic AND m.patient_id = :patient
                  UNION ALL
                  SELECT NULL, true, i.body, i.received_at, NULL, NULL, '{}', NULL, -1
                  FROM whatsapp_inbound i WHERE i.clinic_id = :clinic AND i.patient_id = :patient) x
                ORDER BY at DESC, o DESC LIMIT 100""")
                .param("clinic", CurrentActor.require().clinicId()).param("patient", patientId)
                .query((rs, n) -> new Bubble(rs.getObject(1, UUID.class), rs.getBoolean(2), rs.getString(3),
                        time.local(rs.getTimestamp(4).toInstant()), rs.getString(5), rs.getString(6),
                        List.of((String[]) rs.getArray(7).getArray()), rs.getString(8))).list().reversed();
    }

    public record Tap(@NotNull UUID messageId, @NotNull MessageTemplate.Button button) {}

    public record Typed(@NotBlank @Size(max = 500) String text) {}

    public record Outcome(String outcome) {}

    /** Simulated phone: the patient taps a button. */
    @PostMapping("/chats/{patientId}/tap")
    Outcome tap(@PathVariable UUID patientId, @Valid @RequestBody Tap b) {
        return new Outcome(inbound.process(new InboundProcessor.Inbound("sim-in-" + UUID.randomUUID(), number(patientId),
                b.messageId() + ":" + b.button(), null)));
    }

    /** Simulated phone: the patient writes something. */
    @PostMapping("/chats/{patientId}/text")
    Outcome text(@PathVariable UUID patientId, @Valid @RequestBody Typed b) {
        return new Outcome(inbound.process(new InboundProcessor.Inbound("sim-in-" + UUID.randomUUID(), number(patientId),
                null, b.text())));
    }

    private PhoneNumber number(UUID patientId) {
        if (!simulated()) throw ApiException.notFound(); // staff never speak for a real patient
        Actor actor = CurrentActor.require();
        return new PhoneNumber(jdbc.sql("SELECT whatsapp_number FROM patient WHERE id = ? AND clinic_id = ? "
                + "AND whatsapp_number IS NOT NULL").params(patientId, actor.clinicId()).query(String.class).optional()
                .orElseThrow(ApiException::notFound));
    }

    private boolean simulated() {
        return props.mode() == WhatsAppProperties.Mode.SIMULATED;
    }
}
