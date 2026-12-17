package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.carerelay.support.Fixtures;
import com.carerelay.support.FlowTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * T03 (BR02, BR03): many patients race for one slot and exactly one wins; a retried confirm with the same
 * Idempotency-Key gives the same visit, never a second one; staff booking records both the staff actor and the
 * patient (the T01 item moved to Week 2).
 */
class T03BookingRaceTest extends FlowTest {
    UUID slot;

    @BeforeEach
    void setUp() {
        baseClinic();
        slot = slot(ist(2027, 6, 14, 9, 0));
    }

    @Test
    void hundredPatientsRaceForOneSlotAndExactlyOneHolds() throws Exception {
        List<Auth> sessions = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            Fixtures.Account p = fx.patient(c, "R%03d".formatted(i));
            sessions.add(login(c.id(), p.login()));
        }
        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (Auth s : sessions) {
            Callable<Integer> task = () -> {
                go.await();
                return status(postJson(s, "/api/v1/holds", key(), "{\"slotId\":\"%s\"}".formatted(slot)));
            };
            results.add(pool.submit(task));
        }
        go.countDown();
        int created = 0, conflict = 0;
        for (Future<Integer> f : results) {
            int code = f.get();
            if (code == 201) created++;
            else if (code == 409) conflict++;
        }
        pool.shutdown();
        assertThat(created).isEqualTo(1);
        assertThat(conflict).isEqualTo(99);
        assertThat(slotStatus(slot)).isEqualTo("HELD");
        assertThat(count("SELECT count(*) FROM reservation WHERE slot_id = ? AND state = 'ACTIVE'", slot)).isEqualTo(1);
        assertIntegrity(login(c.id(), "reception"));
    }

    @Test
    void retriedConfirmWithTheSameKeyReturnsTheSameVisit() throws Exception {
        Fixtures.Account p = fx.patient(c, "P001");
        Auth s = login(c.id(), "P001");
        MvcResult hold = postJson(s, "/api/v1/holds", "h-1", "{\"slotId\":\"%s\"}".formatted(slot));
        assertThat(status(hold)).isEqualTo(201);
        // the same hold request again is a replay, not a second hold
        MvcResult again = postJson(s, "/api/v1/holds", "h-1", "{\"slotId\":\"%s\"}".formatted(slot));
        assertThat(status(again)).isEqualTo(201);
        assertThat(again.getResponse().getHeader("Idempotent-Replay")).isEqualTo("true");
        assertThat((String) read(again, "$.holdId")).isEqualTo(read(hold, "$.holdId"));
        // same key with a different body is refused
        UUID other = slot(ist(2027, 6, 14, 9, 30));
        assertThat(status(postJson(s, "/api/v1/holds", "h-1", "{\"slotId\":\"%s\"}".formatted(other))))
                .isEqualTo(409);

        String confirmUrl = "/api/v1/holds/" + read(hold, "$.holdId") + "/confirm";
        MvcResult first = postJson(s, confirmUrl, "c-1", null);
        MvcResult second = postJson(s, confirmUrl, "c-1", null);
        assertThat(status(first)).isEqualTo(201);
        assertThat(status(second)).isEqualTo(201);
        assertThat((String) read(second, "$.appointmentId")).isEqualTo(read(first, "$.appointmentId"));
        assertThat(count("SELECT count(*) FROM appointment WHERE patient_id = ?", p.profileId())).isEqualTo(1);
        assertThat(slotStatus(slot)).isEqualTo("BOOKED");
        // a new key on a consumed hold is refused: the hold is gone
        assertThat(status(postJson(s, confirmUrl, "c-2", null))).isEqualTo(409);
        // a hold without an Idempotency-Key is a client error
        assertThat(status(postJson(s, "/api/v1/holds", null, "{\"slotId\":\"%s\"}".formatted(other))))
                .isEqualTo(400);
    }

    @Test
    void staffBookingRecordsStaffActorAndPatient() throws Exception {
        Fixtures.Account p = fx.patient(c, "P001");
        Auth staff = login(c.id(), "reception");
        UUID visit = book(staff, slot, p.profileId());
        var row = jdbc.sql("SELECT patient_id, booked_by, booking_channel FROM appointment WHERE id = ?").param(visit)
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getString(3))).single();
        assertThat(row).containsExactly(p.profileId().toString(), admin.userId().toString(), "STAFF");
        assertThat(count("SELECT count(*) FROM decision_event WHERE actor_id = ? AND subject_patient_id = ?",
                admin.userId(), p.profileId())).isPositive();
        // the patient sees it; a doctor cannot book
        Auth patient = login(c.id(), "P001");
        assertThat(status(getJson(patient, "/api/v1/appointments/" + visit))).isEqualTo(200);
        Auth doctor = login(c.id(), "rao");
        assertThat(status(postJson(doctor, "/api/v1/holds", key(), "{\"slotId\":\"%s\"}".formatted(slot))))
                .isEqualTo(403);
    }

    @Test
    void patientCannotCancelAnotherPatientsVisit() throws Exception {
        fx.patient(c, "P001");
        Fixtures.Account p2 = fx.patient(c, "P002");
        UUID visit = book(login(c.id(), "P002"), slot, null);
        MvcResult r = call(login(c.id(), "P001"), post("/api/v1/appointments/{id}/cancel", visit), key(),
                "{\"reasonCode\":\"PATIENT_OTHER\"}");
        assertThat(status(r)).isEqualTo(404);
        assertThat(visitStatus(visit)).isEqualTo("BOOKED");
        assertThat(p2).isNotNull();
    }
}
