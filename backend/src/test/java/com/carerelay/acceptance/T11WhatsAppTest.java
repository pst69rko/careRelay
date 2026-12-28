package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.carerelay.support.ClinicFirstTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** T11: booking, cancelling and the waiting list for patients who only use WhatsApp. */
class T11WhatsAppTest extends ClinicFirstTest {
    static final Instant NOON = ist(2027, 6, 11, 12, 0);

    @Test
    void bookingTellsThePatientOnWhatsAppAndKeepsThePurposePrivate() throws Exception {
        UUID asha = patient("Asha Test", number());
        MvcResult r = bookFor(slot(NOON), asha, "Knee pain");
        assertThat(status(r)).as(body(r)).isEqualTo(201);
        dispatcher.runUntilIdle(20);
        String text = jdbc.sql("SELECT body FROM whatsapp_message WHERE id = ?").param(message(asha, "VISIT_BOOKED"))
                .query(String.class).single();
        assertThat(text).contains("Dr Rao", "Fri 11 Jun", "12:00").doesNotContain("Knee", "{{");
        assertThat(body(getJson(desk, "/api/v1/appointments/" + uuid(r, "$.appointmentId"))))
                .contains("\"purpose\":\"Knee pain\"", "\"messageStatus\":\"DELIVERED\"");
        assertIntegrity(desk);
    }

    @Test
    void bookingNeedsANumberAPurposeAndTheOwnClinic() throws Exception {
        UUID slot = slot(NOON);
        String noNumber = "{\"slotId\":\"%s\",\"purpose\":\"x\",\"patient\":{\"fullName\":\"A B\",\"whatsappNumber\":\"\",\"consent\":true}}";
        assertThat(status(postJson(desk, "/api/v1/admin/bookings", key(), noNumber.formatted(slot)))).isEqualTo(422);
        assertThat(status(bookFor(slot, patient("Asha Test", number()), ""))).isEqualTo(422);
        UUID appOnly = fx.patient(c, "PAPP").profileId();
        assertThat(body(bookFor(slot, appOnly, "Fever"))).contains("whatsappNumber");
        assertThat(slotStatus(slot)).isEqualTo("AVAILABLE");

        // another clinic's administrator can book neither here nor for this patient
        UUID ours = patient("Asha Test", number());
        var other = fx.clinic();
        fx.admin(other, "reception");
        desk = login(other.id(), "reception");
        assertThat(status(bookFor(slot, ours, "Fever"))).isEqualTo(404);
        assertThat(status(getJson(desk, "/api/v1/patients/" + ours + "/record"))).isEqualTo(404);
        assertThat(body(getJson(desk, "/api/v1/admin/patients?q=asha"))).isEqualTo("[]");
    }

    @Test
    void cancelledTimeIsOfferedAndAcceptedWithOneTap() throws Exception {
        UUID slot = slot(NOON);
        UUID first = uuid(bookFor(slot, patient("First Test", number()), "Fever"), "$.appointmentId");
        String number = number();
        UUID waiting = patient("Waiting Test", number);
        waitFor(waiting, "2027-06-10", "2027-06-20");
        cancel(first);
        assertThat(offerStatus(waiting)).isEqualTo("PENDING");
        assertThat(jdbc.sql("SELECT expires_at FROM offer WHERE patient_id = ?").param(waiting).query(java.sql.Timestamp.class)
                .single().toInstant()).as("15 minutes on WhatsApp").isEqualTo(T0.plusSeconds(900));
        UUID m = message(waiting, "TIME_OFFERED");

        assertThat(webhook(tapJson("wamid.1" + m, number, m, "ACCEPT"))).isEqualTo(200);
        assertThat(outcome("wamid.1" + m)).isEqualTo("OFFER_ACCEPTED");
        assertThat(slotStatus(slot)).isEqualTo("BOOKED");
        assertThat(jdbc.sql("SELECT purpose FROM appointment WHERE patient_id = ?").param(waiting).query(String.class).single())
                .isEqualTo("Knee pain");
        assertThat(message(waiting, "VISIT_BOOKED")).isNotNull();

        // Meta delivers the same tap again, then the patient taps again: still one visit
        assertThat(webhook(tapJson("wamid.1" + m, number, m, "ACCEPT"))).isEqualTo(200);
        assertThat(webhook(tapJson("wamid.2" + m, number, m, "ACCEPT"))).isEqualTo(200);
        assertThat(outcome("wamid.2" + m)).isEqualTo("REFUSED_OFFER_CLOSED");
        assertThat(count("SELECT count(*) FROM appointment WHERE patient_id = ?", waiting)).isEqualTo(1);
        assertThat(body(getJson(desk, "/api/v1/admin/whatsapp/chats/" + waiting))).contains("You already accepted this time");
        assertIntegrity(desk);
    }

    @Test
    void lateReplyAndDeclineMoveOnToTheNextPatient() throws Exception {
        UUID slot = slot(NOON);
        UUID visit = uuid(bookFor(slot, patient("First Test", number()), "Fever"), "$.appointmentId");
        String n1 = number();
        String n2 = number();
        String n3 = number();
        UUID p1 = patient("One Test", n1);
        UUID p2 = patient("Two Test", n2);
        UUID p3 = patient("Three Test", n3);
        for (UUID p : List.of(p1, p2, p3)) {
            waitFor(p, "2027-06-10", "2027-06-20");
            clock.set(clock.instant().plusSeconds(60));
        }
        cancel(visit);
        UUID m1 = message(p1, "TIME_OFFERED");
        clock.set(clock.instant().plusSeconds(901));
        expirer.expireDue();
        dispatcher.runUntilIdle(20);
        webhook(tapJson("late" + m1, n1, m1, "ACCEPT"));
        assertThat(outcome("late" + m1)).startsWith("REFUSED_");
        assertThat(count("SELECT count(*) FROM appointment WHERE patient_id = ?", p1)).isZero();

        UUID m2 = message(p2, "TIME_OFFERED");
        webhook(tapJson("no" + m2, n2, m2, "DECLINE"));
        assertThat(offerStatus(p2)).isEqualTo("DECLINED");
        assertThat(offerStatus(p3)).isEqualTo("PENDING");
    }

    @Test
    void twoAnswersAtTheSameMomentBookOnce() throws Exception {
        UUID slot = slot(NOON);
        UUID visit = uuid(bookFor(slot, patient("First Test", number()), "Fever"), "$.appointmentId");
        String number = number();
        UUID p = patient("Quick Test", number);
        waitFor(p, "2027-06-10", "2027-06-20");
        cancel(visit);
        UUID m = message(p, "TIME_OFFERED");
        try (var pool = Executors.newFixedThreadPool(6)) {
            List<Callable<Integer>> taps = java.util.stream.IntStream.range(0, 6).<Callable<Integer>>mapToObj(i -> () -> {
                String json = tapJson("race" + (i / 2) + m, number, m, i < 4 ? "ACCEPT" : "DECLINE");
                return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/whatsapp/webhook").contentType("application/json").content(json)
                        .header("X-Hub-Signature-256", sign(json, APP_SECRET))).andReturn().getResponse().getStatus();
            }).toList();
            for (var f : pool.invokeAll(taps)) assertThat(f.get()).isEqualTo(200);
        }
        assertThat(count("SELECT count(*) FROM whatsapp_inbound WHERE provider_id LIKE ?", "race%" + m)).isEqualTo(3);
        long visits = count("SELECT count(*) FROM appointment WHERE patient_id = ? AND status = 'BOOKED'", p);
        assertThat(visits).isEqualTo("ACCEPTED".equals(offerStatus(p)) ? 1 : 0);
        assertIntegrity(desk);
    }

    @Test
    void onlyMetaAndOnlyThePatientsOwnNumberCount() throws Exception {
        UUID visit = uuid(bookFor(slot(NOON), patient("First Test", number()), "Fever"), "$.appointmentId");
        String number = number();
        UUID p = patient("Owner Test", number);
        waitFor(p, "2027-06-10", "2027-06-20");
        cancel(visit);
        UUID m = message(p, "TIME_OFFERED");
        String json = tapJson("forged" + m, number, m, "ACCEPT");
        assertThat(webhook(json, null)).isEqualTo(403);
        assertThat(webhook(json, sign(json, "wrong-secret"))).isEqualTo(403);
        assertThat(webhook(json, sign(json + " ", APP_SECRET))).as("signature of another body").isEqualTo(403);
        assertThat(webhook(tapJson("stranger" + m, number(), m, "ACCEPT"))).isEqualTo(200);
        assertThat(outcome("stranger" + m)).isEqualTo("IGNORED_UNKNOWN_BUTTON");
        assertThat(offerStatus(p)).isEqualTo("PENDING");

        MvcResult ok = mvc.perform(get("/api/v1/whatsapp/webhook").param("hub.mode", "subscribe")
                .param("hub.verify_token", "verify-me").param("hub.challenge", "12345")).andReturn();
        assertThat(body(ok)).isEqualTo("12345");
        assertThat(status(mvc.perform(get("/api/v1/whatsapp/webhook").param("hub.mode", "subscribe")
                .param("hub.verify_token", "guess").param("hub.challenge", "12345")).andReturn())).isEqualTo(403);
    }

    @Test
    void undeliverableOfferSkipsAheadAndUndeliverableBookingBecomesACall() throws Exception {
        UUID unreachable = patient("Unreachable Test", "+915552220000");
        UUID booked = uuid(bookFor(slot(NOON), unreachable, "Fever"), "$.appointmentId");
        dispatcher.runUntilIdle(20);
        assertThat(count("SELECT count(*) FROM call_task WHERE kind = 'MESSAGE_FAILED' AND patient_id = ?", unreachable)).isEqualTo(1);
        assertThat(body(getJson(desk, "/api/v1/admin/tasks"))).contains("MESSAGE_FAILED", "+915552220000");

        UUID alsoUnreachable = patient("Gone Test", "+915553330000");
        UUID next = patient("Next Test", number());
        waitFor(alsoUnreachable, "2027-06-10", "2027-06-20");
        clock.set(clock.instant().plusSeconds(60));
        waitFor(next, "2027-06-10", "2027-06-20");
        cancel(booked);
        assertThat(offerStatus(alsoUnreachable)).isNotEqualTo("PENDING");
        assertThat(offerStatus(next)).isEqualTo("PENDING");
    }

    @Test
    void offersWaitUntilMorningAndStopWorksForGood() throws Exception {
        String number = number();
        UUID visit = uuid(bookFor(slot(NOON), patient("First Test", number()), "Fever"), "$.appointmentId");
        UUID p = patient("Night Test", number);
        waitFor(p, "2027-06-10", "2027-06-20");
        clock.set(ist(2027, 6, 10, 22, 30));
        desk = login(c.id(), "reception");
        cancel(visit);
        assertThat(offerStatus(p)).as("nobody is asked at night").isNull();
        clock.set(ist(2027, 6, 11, 8, 0));
        dispatcher.runUntilIdle(20);
        assertThat(offerStatus(p)).isEqualTo("PENDING");

        webhook(textJson("stop" + p, number, " stop "));
        assertThat(outcome("stop" + p)).isEqualTo("OPTED_OUT");
        assertThat(jdbc.sql("SELECT channel FROM wait_entry WHERE patient_id = ?").param(p).query(String.class).single())
                .as("still waiting, by phone").isEqualTo("CALL");
        webhook(textJson("start" + p, number, "START"));
        assertThat(outcome("start" + p)).isEqualTo("OPTED_IN");
        webhook(textJson("free" + p, number, "Can I bring my old reports?"));
        assertThat(count("SELECT count(*) FROM inbox_item WHERE recipient_id = ? AND body LIKE 'Can I bring%'", admin.userId()))
                .isEqualTo(1);
    }

    @Test
    void receiptsNeverMoveAMessageBackwards() throws Exception {
        UUID p = patient("Receipt Test", number());
        bookFor(slot(NOON), p, "Fever");
        dispatcher.runUntilIdle(20);
        UUID m = message(p, "VISIT_BOOKED");
        String provider = jdbc.sql("SELECT provider_id FROM whatsapp_message WHERE id = ?").param(m).query(String.class).single();
        for (String s : List.of("read", "delivered", "sent")) {
            webhook(envelope("\"statuses\":[{\"id\":\"%s\",\"status\":\"%s\"}]".formatted(provider, s)));
        }
        assertThat(jdbc.sql("SELECT status FROM whatsapp_message WHERE id = ?").param(m).query(String.class).single()).isEqualTo("READ");
    }
}
