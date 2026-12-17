package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.carerelay.support.Fixtures;
import com.carerelay.support.FlowTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * T06 (BR07): replays the worked scenario of spec 8.5 end to end through the HTTP API, the outbox worker and the
 * expiry worker. 10 June 2027, Dr Rao, vacancy V1 12:00-12:30 IST.
 */
class T06RecoveryScenarioTest extends FlowTest {
    Fixtures.Account x, a, b, cc;
    UUID v1Slot, cVisit, cOldSlot;
    UUID xVisit;

    @BeforeEach
    void setUp() throws Exception {
        baseClinic();
        x = fx.patient(c, "PX");
        a = fx.patient(c, "PA");
        b = fx.patient(c, "PB");
        cc = fx.patient(c, "PC");
        v1Slot = slot(ist(2027, 6, 10, 12, 0));
        cOldSlot = slot(ist(2027, 6, 24, 12, 0));
        xVisit = fx.book(c, v1Slot, x);
        cVisit = fx.book(c, cOldSlot, cc);
        // queue order by join time: A, B, C
        clock.set(ist(2027, 6, 10, 9, 0));
        join("PA", "{\"doctorId\":\"%s\",\"dateRange\":{\"from\":\"2027-06-10\",\"to\":\"2027-06-30\"},"
                + "\"noticeMinutes\":150,\"channel\":\"INBOX\"}");
        clock.set(ist(2027, 6, 10, 9, 1));
        join("PB", "{\"doctorId\":\"%s\",\"dateRange\":{\"from\":\"2027-06-10\",\"to\":\"2027-06-30\"},"
                + "\"noticeMinutes\":0,\"channel\":\"CALL\"}");
        clock.set(ist(2027, 6, 10, 9, 2));
        join("PC", "{\"doctorId\":\"%s\",\"dateRange\":{\"from\":\"2027-06-10\",\"to\":\"2027-06-23\"},"
                + "\"noticeMinutes\":0,\"channel\":\"INBOX\",\"originalVisitId\":\"" + cVisit + "\"}");
        clock.set(T0);
    }

    void join(String who, String jsonTemplate) throws Exception {
        MvcResult r = postJson(login(c.id(), who), "/api/v1/waitlist", key(), jsonTemplate.formatted(rao.profileId()));
        assertThat(status(r)).as(body(r)).isEqualTo(201);
    }

    String offerOf(Fixtures.Account p, String column) {
        return jdbc.sql("SELECT " + column + "::text FROM offer WHERE patient_id = ? ORDER BY offered_at DESC LIMIT 1")
                .param(p.profileId()).query(String.class).optional().orElse(null);
    }

    @Test
    void workedScenario() throws Exception {
        // 10:00 the patient cancels the noon visit: V1 enters RECOVERY
        MvcResult cancel = postJson(login(c.id(), "PX"), "/api/v1/appointments/" + xVisit + "/cancel", key(),
                "{\"reasonCode\":\"PATIENT_UNWELL\"}");
        assertThat(status(cancel)).as(body(cancel)).isEqualTo(200);
        assertThat(slotStatus(v1Slot)).isEqualTo("RECOVERY");
        dispatcher.runUntilIdle(10);

        // A is skipped (latest reply 09:30), B gets a CALL offer until 10:10 and a call task
        assertThat(offerOf(a, "status")).isNull();
        assertThat(offerOf(b, "status")).isEqualTo("PENDING");
        assertThat(offerOf(b, "channel")).isEqualTo("CALL");
        assertThat(offerOf(b, "expires_at")).startsWith("2027-06-10 04:40"); // 10:10 IST in UTC
        assertThat(slotStatus(v1Slot)).isEqualTo("OFFERED");
        assertThat(count("SELECT count(*) FROM call_task WHERE kind = 'OFFER_CALL' AND patient_id = ?", b.profileId()))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM offer_skip WHERE wait_entry_id IN "
                + "(SELECT id FROM wait_entry WHERE patient_id = ?)", a.profileId())).isPositive();

        // 10:10 B's offer expires; C (EARLIER) gets an inbox offer until 10:20
        clock.set(ist(2027, 6, 10, 10, 10));
        expirer.expireDue();
        dispatcher.runUntilIdle(10);
        assertThat(offerOf(b, "status")).isEqualTo("EXPIRED");
        assertThat(offerOf(cc, "status")).isEqualTo("PENDING");
        assertThat(offerOf(cc, "expires_at")).startsWith("2027-06-10 04:50");
        assertThat(offerOf(a, "status")).isNull();
        UUID cOffer = UUID.fromString(offerOf(cc, "id"));
        assertThat(count("SELECT count(*) FROM inbox_item i JOIN patient p ON p.user_id = i.recipient_id "
                + "WHERE p.id = ? AND i.kind = 'OFFER_CREATED'", cc.profileId())).isEqualTo(1);

        // 10:12 B calls back: the old offer is closed, and a fresh hold on V1 fails (C holds it exclusively)
        clock.set(ist(2027, 6, 10, 10, 12));
        Auth staff = login(c.id(), "reception");
        UUID bOffer = UUID.fromString(offerOf(b, "id"));
        MvcResult late = postJson(staff, "/api/v1/offers/" + bOffer + "/reply", key(), "{\"decision\":\"ACCEPT\"}");
        assertThat(status(late)).isEqualTo(409);
        assertThat((String) read(late, "$.code")).isEqualTo("OFFER_EXPIRED");
        MvcResult fresh = postJson(staff, "/api/v1/holds", key(),
                "{\"slotId\":\"%s\",\"patientId\":\"%s\"}".formatted(v1Slot, b.profileId()));
        assertThat(status(fresh)).isEqualTo(409);
        assertThat((String) read(fresh, "$.code")).isEqualTo("SLOT_TAKEN");

        // 10:14 C accepts: 24 June visit MOVED, successor BOOKED at noon today, 14 days gained
        clock.set(ist(2027, 6, 10, 10, 14));
        Auth patientC = login(c.id(), "PC");
        MvcResult view = getJson(patientC, "/api/v1/offers/" + cOffer);
        assertThat(status(view)).isEqualTo(200);
        MvcResult ok = postJson(patientC, "/api/v1/offers/" + cOffer + "/reply", key(), "{\"decision\":\"ACCEPT\"}");
        assertThat(status(ok)).as(body(ok)).isEqualTo(200);
        UUID successor = uuid(ok, "$.appointmentId");
        assertThat(visitStatus(cVisit)).isEqualTo("MOVED");
        assertThat(visitStatus(successor)).isEqualTo("BOOKED");
        assertThat(slotStatus(v1Slot)).isEqualTo("BOOKED");
        assertThat(slotStatus(cOldSlot)).isEqualTo("REVIEW");
        assertThat(offerOf(cc, "status")).isEqualTo("ACCEPTED");
        assertThat(jdbc.sql("SELECT status || ':' || filled_channel FROM vacancy WHERE source_visit_id = ?")
                .param(xVisit).query(String.class).single()).isEqualTo("FILLED:WAITLIST");
        assertThat(jdbc.sql("SELECT booking_channel FROM appointment WHERE id = ?").param(successor)
                .query(String.class).single()).isEqualTo("WAITLIST");
        // the REVIEW slot is linked to the vacancy whose fill freed it (attribution)
        assertThat(count("SELECT count(*) FROM vacancy WHERE slot_id = ? AND status = 'REVIEW' "
                + "AND source_vacancy_id IS NOT NULL", cOldSlot)).isEqualTo(1);

        clock.set(ist(2027, 6, 10, 10, 15));
        staff = login(c.id(), "reception");
        MvcResult report = getJson(staff, "/api/v1/reports/clinic?from=2027-06-10&to=2027-06-30");
        assertThat(status(report)).isEqualTo(200);
        assertThat((Double) read(report, "$.medianDaysGained")).isEqualTo(14.0);
        assertIntegrity(staff);
    }

    @Test
    void declineMovesToTheNextCandidateAndNoOneLeftReleasesToPublic() throws Exception {
        postJson(login(c.id(), "PX"), "/api/v1/appointments/" + xVisit + "/cancel", key(),
                "{\"reasonCode\":\"PATIENT_OTHER\"}");
        dispatcher.runUntilIdle(10);
        Auth staff = login(c.id(), "reception");
        UUID bOffer = UUID.fromString(offerOf(b, "id"));
        MvcResult declined = postJson(staff, "/api/v1/offers/" + bOffer + "/reply", key(),
                "{\"decision\":\"DECLINE\",\"callOutcome\":\"REACHED_DECLINED\"}");
        assertThat(status(declined)).as(body(declined)).isEqualTo(200);
        dispatcher.runUntilIdle(10);
        UUID cOffer = UUID.fromString(offerOf(cc, "id"));
        // a repeated decline is refused: the offer is already closed
        Auth patientC = login(c.id(), "PC");
        assertThat(status(postJson(patientC, "/api/v1/offers/" + cOffer + "/reply", key(),
                "{\"decision\":\"DECLINE\"}"))).isEqualTo(200);
        assertThat(status(postJson(patientC, "/api/v1/offers/" + cOffer + "/reply", key(),
                "{\"decision\":\"DECLINE\"}"))).isEqualTo(409);
        dispatcher.runUntilIdle(10);
        // nobody eligible is left (A's notice is too long): the time is published
        assertThat(slotStatus(v1Slot)).isEqualTo("AVAILABLE");
        assertThat(jdbc.sql("SELECT status FROM vacancy WHERE source_visit_id = ?").param(xVisit)
                .query(String.class).single()).isEqualTo("PUBLIC");
        assertThat(count("SELECT count(*) FROM offer WHERE patient_id = ?", a.profileId())).isZero();
        assertIntegrity(staff);
    }

    @Test
    void optedOutEntryIsNeverOffered() throws Exception {
        Auth patientB = login(c.id(), "PB");
        String entry = jdbc.sql("SELECT id::text FROM wait_entry WHERE patient_id = ?").param(b.profileId())
                .query(String.class).single();
        MvcResult patch = call(patientB, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .patch("/api/v1/waitlist/" + entry), null, "{\"optedIn\":false}");
        assertThat(status(patch)).as(body(patch)).isEqualTo(200);
        postJson(login(c.id(), "PX"), "/api/v1/appointments/" + xVisit + "/cancel", key(),
                "{\"reasonCode\":\"PATIENT_OTHER\"}");
        dispatcher.runUntilIdle(10);
        assertThat(offerOf(b, "status")).isNull();
        assertThat(offerOf(cc, "status")).isEqualTo("PENDING");
        List<String> reasons = jdbc.sql("SELECT reason FROM offer_skip WHERE wait_entry_id = ?::uuid").param(entry)
                .query(String.class).list();
        assertThat(reasons).isNotNull();
    }
}
