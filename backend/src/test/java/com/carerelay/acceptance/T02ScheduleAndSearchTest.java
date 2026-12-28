package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carerelay.availability.SlotGenerationJob;
import com.carerelay.support.Fixtures;
import com.carerelay.support.IntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/**
 * T02 (BR02-BR03): generate the three-hour schedule twice and get five active slots; a conflicting change is
 * rejected and the booking stays intact; IST and UTC date boundaries; empty search.
 */
class T02ScheduleAndSearchTest extends IntegrationTest {
    static final String MONDAY = "2027-06-14";

    @Autowired SlotGenerationJob job;

    Fixtures.Clinic clinic;
    Fixtures.Account admin;
    Fixtures.Account doctor;
    Fixtures.Account patient;
    Auth adminSession;

    @BeforeEach
    void setUp() throws Exception {
        clinic = fx.clinic();
        admin = fx.admin(clinic, "reception");
        doctor = fx.doctor(clinic, "rao", "Dr Rao");
        patient = fx.patient(clinic, "P001");
        adminSession = login(clinic.id(), "reception");
    }

    static String mondaySchedule(int duration) {
        return """
            {"rules":[{"weekday":1,"localStart":"09:00","localEnd":"12:00","effectiveFrom":"%s","effectiveTo":"%s",
              "durationMinutes":%d,"breaks":[{"localStart":"10:00","localEnd":"10:30"}]}],"exceptions":[]}
            """.formatted(MONDAY, MONDAY, duration);
    }

    void publish(UUID doctorId, int version, String body, int expectedStatus) throws Exception {
        mvc.perform(as(adminSession, put("/api/v1/doctors/{id}/schedule", doctorId))
                        .header("If-Match", "\"" + version + "\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expectedStatus));
    }

    List<Instant> activeSlotStarts(UUID doctorId) {
        return jdbc.sql("SELECT start_at FROM slot WHERE doctor_id = ? AND status <> 'RETIRED' ORDER BY start_at")
                .param(doctorId).query((rs, n) -> rs.getTimestamp(1).toInstant()).list();
    }

    @Test
    void generatingTwiceGivesFiveActiveSlots() throws Exception {
        publish(doctor.profileId(), 0, mondaySchedule(30), 200);
        assertThat(activeSlotStarts(doctor.profileId())).containsExactly(
                ist(2027, 6, 14, 9, 0), ist(2027, 6, 14, 9, 30), ist(2027, 6, 14, 10, 30),
                ist(2027, 6, 14, 11, 0), ist(2027, 6, 14, 11, 30));

        publish(doctor.profileId(), 1, mondaySchedule(30), 200); // same hours again
        job.runAll();                                             // and the nightly run
        assertThat(activeSlotStarts(doctor.profileId())).hasSize(5);
        assertThat(jdbc.sql("SELECT count(*) FROM slot WHERE doctor_id = ?").param(doctor.profileId())
                .query(Long.class).single()).isEqualTo(5L); // nothing retired and re-inserted
    }

    @Test
    void conflictingRuleIsRejectedAndBookingStaysIntact() throws Exception {
        publish(doctor.profileId(), 0, mondaySchedule(30), 200);
        UUID slot930 = jdbc.sql("SELECT id FROM slot WHERE doctor_id = ? AND start_at = ?")
                .params(doctor.profileId(), java.sql.Timestamp.from(ist(2027, 6, 14, 9, 30))).query(UUID.class).single();
        UUID visit = fx.book(clinic, slot930, patient);

        mvc.perform(as(adminSession, put("/api/v1/doctors/{id}/schedule", doctor.profileId()))
                        .header("If-Match", "1").contentType(MediaType.APPLICATION_JSON).content(mondaySchedule(60)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SCHEDULE_CONFLICT"))
                .andExpect(jsonPath("$.details.conflicts", hasSize(1)))
                .andExpect(jsonPath("$.details.conflicts[0].slotId").value(slot930.toString()))
                .andExpect(jsonPath("$.details.conflicts[0].startAt").value("2027-06-14T09:30:00+05:30"));

        assertThat(jdbc.sql("SELECT status FROM appointment WHERE id = ?").param(visit).query(String.class).single())
                .isEqualTo("BOOKED");
        assertThat(jdbc.sql("SELECT status FROM slot WHERE id = ?").param(slot930).query(String.class).single())
                .isEqualTo("BOOKED");
        assertThat(activeSlotStarts(doctor.profileId())).hasSize(5);
        assertThat(jdbc.sql("SELECT schedule_version FROM doctor WHERE id = ?").param(doctor.profileId())
                .query(Integer.class).single()).isEqualTo(1);

        // the preview explains the same conflict without writing anything
        mvc.perform(as(adminSession, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/doctors/{id}/schedule/preview", doctor.profileId()))
                        .contentType(MediaType.APPLICATION_JSON).content(mondaySchedule(60)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.affectedBookings").value(1))
                .andExpect(jsonPath("$.conflicts", hasSize(1)));
    }

    @Test
    void staleVersionIsRejected() throws Exception {
        publish(doctor.profileId(), 0, mondaySchedule(30), 200);
        mvc.perform(as(adminSession, put("/api/v1/doctors/{id}/schedule", doctor.profileId()))
                        .header("If-Match", "0").contentType(MediaType.APPLICATION_JSON).content(mondaySchedule(30)))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
    }

    @Test
    void invalidRulesAreRejectedWithFieldErrors() throws Exception {
        String overnight = """
            {"rules":[{"weekday":1,"localStart":"18:00","localEnd":"09:00","effectiveFrom":"%s"}]}""".formatted(MONDAY);
        mvc.perform(as(adminSession, put("/api/v1/doctors/{id}/schedule", doctor.profileId()))
                        .header("If-Match", "0").contentType(MediaType.APPLICATION_JSON).content(overnight))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("rules[0].localEnd"));
    }

    @Test
    void searchUsesClinicLocalDatesAndCutoff() throws Exception {
        publish(doctor.profileId(), 0, mondaySchedule(30), 200);
        Fixtures.Account night = fx.doctor(clinic, "night", "Dr Night");
        // 00:00-01:00 IST on Monday is 18:30-19:30 UTC on Sunday
        publish(night.profileId(), 0, """
            {"rules":[{"weekday":1,"localStart":"00:00","localEnd":"01:00","effectiveFrom":"%s","effectiveTo":"%s",
              "durationMinutes":30}]}""".formatted(MONDAY, MONDAY), 200);
        Auth p = login(clinic.id(), "P001");

        mvc.perform(get("/api/v1/slots").param("date", MONDAY).with(p))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(7)))
                .andExpect(jsonPath("$.items[0].startAt").value("2027-06-14T00:00:00+05:30"))
                .andExpect(jsonPath("$.items[0].doctorName").value("Dr Night"))
                .andExpect(jsonPath("$.items[2].startAt").value("2027-06-14T09:00:00+05:30"))
                .andExpect(jsonPath("$.items[2].location").value("Clinic A"))
                .andExpect(jsonPath("$.items[2].durationMinutes").value(30))
                .andExpect(jsonPath("$.serverNow", endsWith("+05:30")));

        // the UTC date of the night slots (13 June) is an empty IST day: empty is a success
        mvc.perform(get("/api/v1/slots").param("date", "2027-06-13").with(p))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));

        mvc.perform(get("/api/v1/slots").param("date", MONDAY).param("doctorId", doctor.profileId().toString()).with(p))
                .andExpect(jsonPath("$.items", hasSize(5)));

        // booked times are not offered
        UUID slot930 = jdbc.sql("SELECT id FROM slot WHERE doctor_id = ? AND start_at = ?")
                .params(doctor.profileId(), java.sql.Timestamp.from(ist(2027, 6, 14, 9, 30))).query(UUID.class).single();
        fx.book(clinic, slot930, fx.patient(clinic, "P002"));
        mvc.perform(get("/api/v1/slots").param("date", MONDAY).param("doctorId", doctor.profileId().toString()).with(p))
                .andExpect(jsonPath("$.items", hasSize(4)));

        // 20-minute cutoff: at 08:45 the 09:00 start is too close; at 08:39 it is still offered
        clock.set(ist(2027, 6, 14, 8, 45));
        p = login(clinic.id(), "P001"); // access tokens last 15 minutes
        mvc.perform(get("/api/v1/slots").param("date", MONDAY).param("doctorId", doctor.profileId().toString()).with(p))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[0].startAt").value("2027-06-14T10:30:00+05:30"));
        clock.set(ist(2027, 6, 14, 8, 39));
        p = login(clinic.id(), "P001"); // access tokens last 15 minutes
        mvc.perform(get("/api/v1/slots").param("date", MONDAY).param("doctorId", doctor.profileId().toString()).with(p))
                .andExpect(jsonPath("$.items[0].startAt").value("2027-06-14T09:00:00+05:30"));
    }

    @Test
    void calendarCountsFreeTimesPerClinicLocalDay() throws Exception {
        publish(doctor.profileId(), 0, mondaySchedule(30), 200);
        Auth p = login(clinic.id(), "P001");
        mvc.perform(get("/api/v1/slots/days").param("doctorId", doctor.profileId().toString()).with(p))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].date").value(MONDAY))
                .andExpect(jsonPath("$[0].free").value(5));

        // a booked time no longer counts, the same as in search
        UUID first = jdbc.sql("SELECT id FROM slot WHERE doctor_id = ? ORDER BY start_at LIMIT 1")
                .param(doctor.profileId()).query(UUID.class).single();
        fx.book(clinic, first, fx.patient(clinic, "P002"));
        mvc.perform(get("/api/v1/slots/days").with(p)).andExpect(jsonPath("$[0].free").value(4));

        fx.doctor(clinic, "iyer", "Dr Iyer");
        mvc.perform(get("/api/v1/slots/days").with(login(clinic.id(), "iyer"))).andExpect(status().isForbidden());
    }

    @Test
    void searchPagesWithCursor() throws Exception {
        // Mon-Fri 08:00-20:00 in 15-minute visits gives well over one page of 50
        StringBuilder rules = new StringBuilder();
        for (int d = 1; d <= 5; d++) {
            if (d > 1) rules.append(',');
            rules.append("""
                {"weekday":%d,"localStart":"08:00","localEnd":"20:00","effectiveFrom":"2027-06-01","durationMinutes":15}"""
                    .formatted(d));
        }
        publish(doctor.profileId(), 0, "{\"rules\":[" + rules + "]}", 200);
        Auth p = login(clinic.id(), "P001");
        String body = mvc.perform(get("/api/v1/slots").with(p)).andExpect(jsonPath("$.items", hasSize(50)))
                .andReturn().getResponse().getContentAsString();
        String cursor = com.jayway.jsonpath.JsonPath.read(body, "$.nextCursor");
        String last = com.jayway.jsonpath.JsonPath.read(body, "$.items[49].startAt");
        String next = mvc.perform(get("/api/v1/slots").param("cursor", cursor).with(p))
                .andExpect(jsonPath("$.items", hasSize(50))).andReturn().getResponse().getContentAsString();
        String firstOfNext = com.jayway.jsonpath.JsonPath.read(next, "$.items[0].startAt");
        assertThat(java.time.OffsetDateTime.parse(firstOfNext)).isAfter(java.time.OffsetDateTime.parse(last));
    }

    @Test
    void generatedScheduleIsVisibleToTheDoctor() throws Exception {
        publish(doctor.profileId(), 0, mondaySchedule(30), 200);
        Auth d = login(clinic.id(), "rao");
        mvc.perform(get("/api/v1/doctors/{id}/slots", doctor.profileId()).param("date", MONDAY).with(d))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(5)))
                .andExpect(jsonPath("$.items[0].status").value("AVAILABLE"));
        mvc.perform(get("/api/v1/doctors/{id}/schedule", doctor.profileId()).with(d))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduleVersion").value(1))
                .andExpect(jsonPath("$.rules[0].breaks[0].localStart").value("10:00:00"));
    }
}
