package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.carerelay.support.ClinicFirstTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * T15: the administrator cancels a visit and chooses who gets the time (ADR 0015). WhatsApp asks, and only a yes
 * schedules it. Also covered: the three-status day, the message on completion and the reminder an hour before.
 */
@TestPropertySource(properties = "carerelay.recovery-mode=STAFF")
class T15StaffRefillTest extends ClinicFirstTest {

    private static final String DAY = "2027-06-10";

    private UUID visitAt(java.time.Instant start) throws Exception {
        return uuid(bookFor(slot(start), patient("Kabir Test", number()), "Follow-up"), "$.appointmentId");
    }

    private MvcResult cancelFor(UUID visit, String reason) throws Exception {
        MvcResult r = postJson(desk, "/api/v1/appointments/" + visit + "/cancel", key(), "{\"reasonCode\":\"%s\"}".formatted(reason));
        dispatcher.runUntilIdle(20);
        return r;
    }

    private void waitWith(UUID patient, String windows) throws Exception {
        MvcResult r = postJson(desk, "/api/v1/waitlist", key(), ("{\"doctorId\":\"%s\",\"patientId\":\"%s\",\"localWindows\":%s,"
                + "\"purpose\":\"Headaches\",\"dateRange\":{\"from\":\"%s\",\"to\":\"2027-06-30\"}}")
                .formatted(rao.profileId(), patient, windows, DAY));
        assertThat(status(r)).as(body(r)).isEqualTo(201);
    }

    private MvcResult list(UUID vacancy) throws Exception {
        return getJson(desk, "/api/v1/admin/vacancies/" + vacancy + "/candidates");
    }

    private MvcResult ask(UUID vacancy, UUID patient) throws Exception {
        List<String> entry = read(list(vacancy), "$.candidates[?(@.patientId=='%s')].entryId".formatted(patient));
        MvcResult r = postJson(desk, "/api/v1/admin/vacancies/" + vacancy + "/ask", key(),
                "{\"waitEntryId\":\"%s\"}".formatted(entry.getFirst()));
        dispatcher.runUntilIdle(20);
        return r;
    }

    private void answer(UUID patient, String number, String button) throws Exception {
        UUID m = message(patient, "TIME_OFFERED");
        webhook(tapJson("t15" + m + button, number, m, button));
    }

    @Test
    void onlyAYesSchedulesTheChosenPatient() throws Exception {
        UUID visit = visitAt(ist(2027, 6, 10, 11, 0));
        UUID slot = jdbc.sql("SELECT slot_id FROM appointment WHERE id = ?").param(visit).query(UUID.class).single();
        String afternoonNo = number();
        String nilaNo = number();
        UUID afternoon = patient("Farah Test", afternoonNo);
        waitWith(afternoon, "[{\"weekday\":4,\"from\":\"13:00\",\"to\":\"20:00\"}]");
        UUID nila = patient("Nila Test", nilaNo);
        waitWith(nila, "[]");

        MvcResult cancelled = cancelFor(visit, "PATIENT_OTHER");
        assertThat(status(cancelled)).as(body(cancelled)).isEqualTo(200);
        UUID vacancy = uuid(cancelled, "$.vacancyId");
        assertThat(message(nila, "TIME_OFFERED")).as("nobody is asked until the administrator chooses").isNull();
        assertThat(slotStatus(slot)).as("and nobody else can take it").isEqualTo("RECOVERY");
        MvcResult board = getJson(desk, "/api/v1/admin/board?date=" + DAY);
        assertThat((List<String>) read(board, "$.doctors[0].items[*].visit.status")).containsExactly("CANCELLED_PATIENT");
        assertThat((List<Integer>) read(getJson(desk, "/api/v1/admin/vacancies"), "$.items[*].waiting")).containsExactly(2);

        // those who can come at that time are first, although they joined later
        assertThat((List<String>) read(list(vacancy), "$.candidates[*].name")).containsExactly("Nila Test", "Farah Test");

        assertThat(status(ask(vacancy, afternoon))).isEqualTo(200);
        assertThat(slotStatus(slot)).isEqualTo("OFFERED");
        assertThat(status(ask(vacancy, nila))).as("one question at a time").isEqualTo(409);
        answer(afternoon, afternoonNo, "DECLINE");
        assertThat(visitsOf(afternoon)).isZero();
        MvcResult after = list(vacancy);
        assertThat((List<String>) read(after, "$.candidates[*].standing")).containsExactly("READY", "SAID_NO");
        assertThat(status(ask(vacancy, afternoon))).as("a no is a no").isEqualTo(409);

        assertThat(status(ask(vacancy, nila))).isEqualTo(200);
        assertThat(visitsOf(nila)).isZero();
        answer(nila, nilaNo, "ACCEPT");
        assertThat(visitsOf(nila)).isEqualTo(1);
        assertThat(slotStatus(slot)).isEqualTo("BOOKED");
        assertThat(jdbc.sql("SELECT status FROM vacancy WHERE id = ?").param(vacancy).query(String.class).single()).isEqualTo("FILLED");
        assertThat(count("SELECT count(*) FROM wait_entry WHERE patient_id = ? AND status = 'ACTIVE'", nila)).isZero();
        assertIntegrity(desk);
    }

    @Test
    void aQuestionCanBeTakenBackAndAskedAgain() throws Exception {
        UUID visit = visitAt(ist(2027, 6, 10, 15, 0));
        UUID one = patient("One Test", number());
        waitWith(one, "[]");
        UUID vacancy = uuid(cancelFor(visit, "CLINIC_OTHER"), "$.vacancyId");
        UUID offer = uuid(ask(vacancy, one), "$.asked.offerId");
        assertThat(status(postJson(desk, "/api/v1/admin/offers/" + offer + "/take-back", key(), null))).isEqualTo(204);
        dispatcher.runUntilIdle(20);
        assertThat(message(one, "OFFER_ENDED")).isNotNull();
        assertThat(status(ask(vacancy, one))).isEqualTo(200);

        // no answer: the reply time ends, the time stays with the administrator
        clock.set(ist(2027, 6, 10, 12, 1));
        expirer.expireDue();
        dispatcher.runUntilIdle(20);
        desk = login(c.id(), "reception");
        assertThat((List<String>) read(list(vacancy), "$.candidates[*].standing")).containsExactly("NO_ANSWER");
        assertIntegrity(desk);
    }

    @Test
    void theTimeCanGoToSomebodyWhoIsNotOnTheListOrBackToEverybody() throws Exception {
        UUID first = visitAt(ist(2027, 6, 10, 15, 0));
        UUID second = visitAt(ist(2027, 6, 10, 16, 0));
        waitWith(patient("Waits Test", number()), "[]");
        UUID slot = jdbc.sql("SELECT slot_id FROM appointment WHERE id = ?").param(first).query(UUID.class).single();
        UUID vacancy = uuid(cancelFor(first, "PATIENT_OTHER"), "$.vacancyId");
        assertThat(status(bookFor(slot, patient("Walks In", number()), "Fever"))).isEqualTo(201);
        assertThat(jdbc.sql("SELECT filled_channel FROM vacancy WHERE id = ?").param(vacancy).query(String.class).single()).isEqualTo("STAFF");

        UUID open = uuid(cancelFor(second, "PATIENT_OTHER"), "$.vacancyId");
        MvcResult r = postJson(desk, "/api/v1/admin/vacancies/" + open + "/release", key(), "{\"target\":\"PUBLIC\"}");
        assertThat(status(r)).as(body(r)).isEqualTo(200);
        assertThat((List<?>) read(getJson(desk, "/api/v1/slots?date=" + DAY), "$.items")).hasSize(1);
        assertIntegrity(desk);
    }

    @Test
    void whatHappensToTheTimeDependsOnTheReason() throws Exception {
        UUID alone = visitAt(ist(2027, 6, 10, 14, 0));
        cancelFor(alone, "PATIENT_OTHER");
        assertThat(slotOf(alone)).as("nobody waits, so everybody may book it").isEqualTo("AVAILABLE");

        UUID away = visitAt(ist(2027, 6, 10, 15, 0));
        waitWith(patient("Waits Test", number()), "[]");
        assertThat(body(cancelFor(away, "DOCTOR_UNAVAILABLE"))).contains("CANCELLED_PROVIDER").doesNotContain("vacancyId\":\"");
        assertThat(slotOf(away)).isEqualTo("BLOCKED");

        UUID missed = visitAt(ist(2027, 6, 10, 10, 30));
        assertThat(status(cancelFor(missed, "DID_NOT_COME"))).as("they can still come").isEqualTo(409);
        clock.set(ist(2027, 6, 10, 10, 45));
        desk = login(c.id(), "reception");
        assertThat(status(cancelFor(missed, "DID_NOT_COME"))).isEqualTo(200);
        assertThat(visitStatus(missed)).isEqualTo("NO_SHOW");
        assertThat(message(patientOf(missed), "VISIT_CANCELLED")).isNull();
        assertIntegrity(desk);
    }

    @Test
    void completingAVisitThanksThePatientAndTheReminderComesAnHourBefore() throws Exception {
        UUID visit = visitAt(ist(2027, 6, 10, 12, 0));
        UUID patient = patientOf(visit);
        assertThat(status(complete(visit))).as("not before it starts").isEqualTo(409);
        clock.set(ist(2027, 6, 10, 10, 59));
        dispatcher.runUntilIdle(20);
        assertThat(message(patient, "VISIT_REMINDER")).isNull();
        clock.set(ist(2027, 6, 10, 11, 0));
        dispatcher.runUntilIdle(20);
        assertThat(message(patient, "VISIT_REMINDER")).isNotNull();

        clock.set(ist(2027, 6, 10, 12, 5));
        desk = login(c.id(), "reception");
        assertThat(status(complete(visit))).isEqualTo(200);
        dispatcher.runUntilIdle(20);
        assertThat(message(patient, "VISIT_COMPLETED")).isNotNull();
        assertThat(status(cancelFor(visit, "PATIENT_OTHER"))).as("a completed visit stays completed").isEqualTo(409);
    }

    private MvcResult complete(UUID visit) throws Exception {
        return postJson(desk, "/api/v1/appointments/" + visit + "/transition", key(), "{\"targetState\":\"COMPLETED\"}");
    }

    private long visitsOf(UUID patient) {
        return count("SELECT count(*) FROM appointment WHERE patient_id = ? AND status = 'BOOKED'", patient);
    }

    private UUID patientOf(UUID visit) {
        return jdbc.sql("SELECT patient_id FROM appointment WHERE id = ?").param(visit).query(UUID.class).single();
    }

    private String slotOf(UUID visit) {
        return slotStatus(jdbc.sql("SELECT slot_id FROM appointment WHERE id = ?").param(visit).query(UUID.class).single());
    }
}
