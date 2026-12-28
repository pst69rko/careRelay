package com.carerelay.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/** A clinic whose patients only use WhatsApp, and the webhook as Meta would call it. */
public abstract class ClinicFirstTest extends FlowTest {
    private static int next = 1000;
    protected Auth desk;

    @BeforeEach
    void clinicAndDesk() throws Exception {
        baseClinic();
        desk = login(c.id(), "reception");
    }

    /** A number no other test uses. */
    protected static synchronized String number() {
        return "+9155510" + String.format("%05d", ++next).replaceAll("0000$", "0001");
    }

    protected static String patientJson(String name, String number, boolean consent) {
        return "{\"fullName\":\"%s\",\"whatsappNumber\":\"%s\",\"consent\":%s}".formatted(name, number, consent);
    }

    protected UUID patient(String name, String number) throws Exception {
        MvcResult r = postJson(desk, "/api/v1/admin/patients", null, patientJson(name, number, true));
        assertThat(status(r)).as(body(r)).isEqualTo(200);
        return uuid(r, "$.id");
    }

    protected MvcResult bookFor(UUID slot, UUID patient, String purpose) throws Exception {
        return postJson(desk, "/api/v1/admin/bookings", key(),
                "{\"slotId\":\"%s\",\"patientId\":\"%s\",\"purpose\":\"%s\"}".formatted(slot, patient, purpose));
    }

    protected void waitFor(UUID patient, String from, String to) throws Exception {
        MvcResult r = postJson(desk, "/api/v1/waitlist", key(), ("{\"doctorId\":\"%s\",\"patientId\":\"%s\",\"channel\":"
                + "\"WHATSAPP\",\"noticeMinutes\":0,\"purpose\":\"Knee pain\",\"dateRange\":{\"from\":\"%s\",\"to\":\"%s\"}}")
                .formatted(rao.profileId(), patient, from, to));
        assertThat(status(r)).as(body(r)).isEqualTo(201);
    }

    protected void cancel(UUID visit) throws Exception {
        MvcResult r = postJson(desk, "/api/v1/appointments/" + visit + "/cancel", key(), "{\"reasonCode\":\"PATIENT_OTHER\"}");
        assertThat(status(r)).as(body(r)).isEqualTo(200);
        dispatcher.runUntilIdle(20);
    }

    protected UUID message(UUID patient, String template) {
        return jdbc.sql("SELECT id FROM whatsapp_message WHERE patient_id = ? AND template = ? ORDER BY created_at DESC LIMIT 1")
                .params(patient, template).query(UUID.class).optional().orElse(null);
    }

    protected String offerStatus(UUID patient) {
        return jdbc.sql("SELECT status FROM offer WHERE patient_id = ? ORDER BY offered_at DESC LIMIT 1").param(patient)
                .query(String.class).optional().orElse(null);
    }

    protected String outcome(String providerId) {
        return jdbc.sql("SELECT outcome FROM whatsapp_inbound WHERE provider_id = ?").param(providerId).query(String.class)
                .optional().orElse(null);
    }

    protected static String tapJson(String id, String from, UUID message, String button) {
        return envelope("\"messages\":[{\"id\":\"%s\",\"from\":\"%s\",\"type\":\"button\",\"button\":{\"payload\":\"%s:%s\",\"text\":\"x\"}}]"
                .formatted(id, from.substring(1), message, button));
    }

    protected static String textJson(String id, String from, String text) {
        return envelope("\"messages\":[{\"id\":\"%s\",\"from\":\"%s\",\"type\":\"text\",\"text\":{\"body\":\"%s\"}}]"
                .formatted(id, from.substring(1), text));
    }

    protected static String envelope(String value) {
        return "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"changes\":[{\"field\":\"messages\",\"value\":{" + value + "}}]}]}";
    }

    protected int webhook(String json) throws Exception {
        return webhook(json, sign(json, APP_SECRET));
    }

    protected int webhook(String json, String signature) throws Exception {
        var b = post("/api/v1/whatsapp/webhook").contentType(MediaType.APPLICATION_JSON).content(json);
        if (signature != null) b = b.header("X-Hub-Signature-256", signature);
        int status = status(mvc.perform(b).andReturn());
        dispatcher.runUntilIdle(20);
        return status;
    }

    protected static String sign(String json, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(json.getBytes(StandardCharsets.UTF_8)));
    }
}
