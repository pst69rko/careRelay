package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

import com.carerelay.common.security.Actor;
import com.carerelay.common.security.Role;
import com.carerelay.delivery.Housekeeping;
import com.carerelay.support.ClinicFirstTest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MvcResult;

/** T18 (ADR 0017): rules PostgreSQL keeps by itself, whatever the application code does. */
class T18DatabaseGuardsTest extends ClinicFirstTest {
    @Autowired Housekeeping housekeeping;

    // ---- one person, many clinics ---------------------------------------------------------------------------------

    @Test
    void onePersonIsAPatientAtTwoClinics() throws Exception {
        String number = number();
        UUID here = patient("Asha Test", number);
        var other = fx.clinic();
        fx.admin(other, "reception");
        var iyer = fx.doctor(other, "iyer", "Dr Iyer");
        var otherDesk = login(other.id(), "reception");
        MvcResult added = postJson(otherDesk, "/api/v1/admin/patients", null, patientJson("Asha Test", number, true));
        assertThat(status(added)).as(body(added)).isEqualTo(200);
        UUID there = uuid(added, "$.id");
        assertThat(there).as("a record of its own at each clinic").isNotEqualTo(here);

        assertThat(status(bookFor(slot(ist(2027, 6, 11, 12, 0)), here, "Knee pain"))).isEqualTo(201);
        UUID theirSlot = fx.slot(other, iyer.profileId(), ist(2027, 6, 11, 16, 0), ist(2027, 6, 11, 16, 30), "AVAILABLE");
        MvcResult booked = postJson(otherDesk, "/api/v1/admin/bookings", key(),
                "{\"slotId\":\"%s\",\"patientId\":\"%s\",\"purpose\":\"Skin\"}".formatted(theirSlot, there));
        assertThat(status(booked)).as(body(booked)).isEqualTo(201);
        assertThat(status(getJson(otherDesk, "/api/v1/patients/" + here + "/record"))).isEqualTo(404);
    }

    @Test
    void aVisitCannotPointAtAnotherClinicsPatient() {
        var theirs = fx.patient(fx.clinic(), "THEIRS");
        UUID ours = slot(ist(2027, 6, 11, 12, 0));
        assertThatThrownBy(() -> fx.book(c, ours, theirs)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("appointment_patient_id_same_clinic");
    }

    // ---- waiting list ---------------------------------------------------------------------------------------------

    @Test
    void onADoctorsListOnceForAnyDay() throws Exception {
        UUID asha = patient("Asha Test", number());
        waitFor(asha, "2027-06-14", "2027-06-16");
        MvcResult twice = join(rao.profileId(), asha, "2027-06-16", "2027-06-20");
        assertThat(status(twice)).as("16 June is on both").isEqualTo(409);
        assertThat(T18DatabaseGuardsTest.<String>read(twice, "$.code")).isEqualTo("ALREADY_WAITING");

        MvcResult later = join(rao.profileId(), asha, "2027-06-17", "2027-06-20");
        assertThat(status(later)).as("other days are fine").isEqualTo(201);
        var iyer = fx.doctor(c, "iyer", "Dr Iyer");
        assertThat(status(join(iyer.profileId(), asha, "2027-06-14", "2027-06-16"))).as("another doctor").isEqualTo(201);

        String entry = "/api/v1/waitlist/" + uuid(later, "$.id");
        assertThat(T18DatabaseGuardsTest.<String>read(call(desk, patch(entry), null, "{\"dateRange\":{\"from\":\"2027-06-15\",\"to\":\"2027-06-20\"}}"),
                "$.code")).as("nor by changing the days").isEqualTo("ALREADY_WAITING");
        call(desk, delete(entry), null, null);
        assertThat(status(join(rao.profileId(), asha, "2027-06-17", "2027-06-20"))).as("after leaving").isEqualTo(201);
    }

    @Test
    void twoDesksAtTheSameMomentAddOneEntry() throws Exception {
        UUID asha = patient("Asha Test", number());
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> add = () -> status(join(rao.profileId(), asha, "2027-06-14", "2027-06-16"));
            var r = pool.invokeAll(List.of(add, add));
            assertThat(List.of(r.get(0).get(), r.get(1).get())).containsExactlyInAnyOrder(201, 409);
        }
    }

    private MvcResult join(UUID doctor, UUID patient, String from, String to) throws Exception {
        return postJson(desk, "/api/v1/waitlist", key(), ("{\"doctorId\":\"%s\",\"patientId\":\"%s\",\"channel\":\"CALL\","
                + "\"dateRange\":{\"from\":\"%s\",\"to\":\"%s\"}}").formatted(doctor, patient, from, to));
    }

    // ---- kept forever ---------------------------------------------------------------------------------------------

    @Test
    void auditHistoryBillsAndPaymentsCannotBeChangedOrDeleted() throws Exception {
        UUID asha = patient("Asha Test", number());
        UUID visit = uuid(bookFor(slot(ist(2027, 6, 11, 12, 0)), asha, "Knee pain"), "$.appointmentId");
        UUID bill = uuid(postJson(desk, "/api/v1/admin/bills", key(), ("{\"visitId\":\"%s\",\"items\":[{\"description\":"
                + "\"Consultation\",\"quantity\":1,\"unitPrice\":500}]}").formatted(visit)), "$.id");
        assertThat(status(postJson(desk, "/api/v1/admin/bills/" + bill + "/payments", key(),
                "{\"amount\":200,\"method\":\"UPI\"}"))).isEqualTo(200);

        for (String sql : List.of("DELETE FROM decision_event WHERE clinic_id = ?", "DELETE FROM bill_payment WHERE clinic_id = ?",
                "DELETE FROM bill_item WHERE clinic_id = ?", "DELETE FROM bill WHERE clinic_id = ?",
                "UPDATE decision_event SET event = 'X' WHERE clinic_id = ?", "UPDATE bill_payment SET amount = 1 WHERE clinic_id = ?",
                "UPDATE bill SET cancelled_at = now(), cancel_reason = 'x' WHERE clinic_id = ?")) {
            assertThatThrownBy(() -> jdbc.sql(sql).param(c.id()).update()).as(sql).hasMessageContaining("kept forever");
        }
        assertThatThrownBy(() -> jdbc.sql("TRUNCATE decision_event").update()).hasMessageContaining("kept forever");
        assertThatThrownBy(() -> jdbc.sql("UPDATE clinic SET is_demo = true WHERE id = ?").param(c.id()).update())
                .hasMessageContaining("cannot become a demo clinic");
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO bill_payment (clinic_id, bill_id, amount, method, received_by, received_at) "
                + "VALUES (?, ?, 300.01, 'CASH', ?, now())").params(c.id(), bill, admin.userId()).update())
                .hasMessageContaining("more than what is due");
    }

    // ---- the lock between clinics ---------------------------------------------------------------------------------

    /** A new table must be put behind the lock, or named here with a reason. */
    @Test
    void everyTableIsBehindTheLock() {
        assertThat(jdbc.sql("SELECT relname::text FROM pg_class WHERE relkind = 'r' AND relnamespace = current_schema()::regnamespace "
                + "AND NOT (relrowsecurity AND relforcerowsecurity)").query(String.class).list())
                .containsExactlyInAnyOrder("flyway_schema_history", "specialty_catalogue", // no clinic's data
                        "clinic_request"); // written by applicants before their clinic exists; read by the platform administrator
    }

    @Test
    void aSignedInClinicReadsNoAccountsOrRepliesOfOthersAndWritesNothingOfTheirs() {
        var other = fx.clinic();
        fx.admin(other, "reception");
        var iyer = fx.doctor(other, "iyer", "Dr Iyer");
        fx.slot(other, iyer.profileId(), ist(2027, 6, 11, 16, 0), ist(2027, 6, 11, 16, 30), "AVAILABLE");
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken(
                new Actor(admin.userId(), c.id(), Role.ADMIN, "reception", null, null), null));
        SecurityContextHolder.setContext(context);
        try {
            for (String table : List.of("user_account", "auth_session", "request_result", "outbox_job")) {
                assertThat(count("SELECT count(*) FROM " + table + " WHERE clinic_id <> ?", c.id())).as(table).isZero();
            }
            assertThat(count("SELECT count(*) FROM slot WHERE clinic_id = ?", other.id())).as("Find a doctor still works").isEqualTo(1);
            assertThat(jdbc.sql("UPDATE slot SET status = 'BLOCKED' WHERE clinic_id = ?").param(other.id()).update()).isZero();
            assertThat(jdbc.sql("UPDATE clinic SET name = 'x' WHERE id = ?").param(other.id()).update()).isZero();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    // ---- clean-up -------------------------------------------------------------------------------------------------

    @Test
    void endedSignInsAndOldJobsAreRemovedButNotTheHistory() {
        jdbc.sql("UPDATE auth_session SET expires_at = ? WHERE clinic_id = ?")
                .params(java.sql.Timestamp.from(ist(2027, 6, 9, 10, 0)), c.id()).update();
        for (int day : List.of(1, 20)) {
            jdbc.sql("INSERT INTO outbox_job (clinic_id, event_type, aggregate_type, aggregate_id, revision, dedupe_key, status, "
                    + "next_attempt_at, done_at) VALUES (?, 'X', 'X', ?, 1, ?, 'DONE', now(), ?)")
                    .params(c.id(), c.id(), c.id() + ":" + day, java.sql.Timestamp.from(ist(2027, 5, day, 10, 0))).update();
        }
        long history = count("SELECT count(*) FROM decision_event WHERE clinic_id = ?", c.id());
        housekeeping.run();
        assertThat(count("SELECT count(*) FROM auth_session WHERE clinic_id = ?", c.id())).isZero();
        assertThat(count("SELECT count(*) FROM outbox_job WHERE clinic_id = ?", c.id())).as("younger than 30 days").isEqualTo(1);
        assertThat(count("SELECT count(*) FROM decision_event WHERE clinic_id = ?", c.id())).isEqualTo(history);
    }
}
