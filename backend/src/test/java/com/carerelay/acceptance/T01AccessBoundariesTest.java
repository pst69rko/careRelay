package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carerelay.support.Fixtures;
import com.carerelay.support.IntegrationTest;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/**
 * T01 (BR01): a patient cannot see or change another account's visit; nothing leaks across workspaces;
 * doctors cannot touch a colleague's schedule; a legitimate staff action records the staff identity.
 *
 * Week 1 scope: visits can only be read so far. The staff-assisted booking that records both the staff actor
 * and the patient, and the attempted cancel of another patient's visit, are added with holds in Week 2.
 */
class T01AccessBoundariesTest extends IntegrationTest {
    static final String SCHEDULE = """
        {"rules":[{"weekday":1,"localStart":"09:00","localEnd":"12:00","effectiveFrom":"2027-06-14",
          "durationMinutes":30}]}""";

    Fixtures.Clinic a;
    Fixtures.Account adminA;
    Fixtures.Account rao;
    Fixtures.Account iyer;
    Fixtures.Account p1;
    Fixtures.Account p2;
    UUID p2Visit;

    Fixtures.Clinic b;

    @BeforeEach
    void setUp() {
        a = fx.clinic();
        adminA = fx.admin(a, "reception");
        rao = fx.doctor(a, "rao", "Dr Rao");
        iyer = fx.doctor(a, "iyer", "Dr Iyer");
        p1 = fx.patient(a, "P001");
        p2 = fx.patient(a, "P002");
        UUID slot = fx.slot(a, iyer.profileId(), ist(2027, 6, 14, 9, 0), ist(2027, 6, 14, 9, 30), "AVAILABLE");
        p2Visit = fx.book(a, slot, p2);

        b = fx.clinic(); // a second workspace with the same logins
        fx.admin(b, "reception");
        fx.patient(b, "P001");
    }

    String visitSnapshot() {
        return jdbc.sql("SELECT status || ':' || version || ':' || patient_id FROM appointment WHERE id = ?")
                .param(p2Visit).query(String.class).single();
    }

    @Test
    void patientCannotSeeAnotherPatientsVisit() throws Exception {
        String before = visitSnapshot();
        Cookie s1 = login(a.id(), "P001");

        mvc.perform(get("/api/v1/appointments/{id}", p2Visit).cookie(s1))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        // asking for P2's list with P2's id still returns only the caller's own visits
        mvc.perform(get("/api/v1/appointments").param("patientId", p2.profileId().toString()).cookie(s1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        // writes on another patient's visit change nothing (no write endpoint exists yet in Week 1)
        mvc.perform(as(s1, post("/api/v1/appointments/{id}/cancel", p2Visit))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reasonCode\":\"PATIENT_OTHER\",\"version\":0}"))
                .andExpect(status().is4xxClientError());
        assertThat(visitSnapshot()).isEqualTo(before);

        // the owner sees it
        Cookie s2 = login(a.id(), "P002");
        mvc.perform(get("/api/v1/appointments/{id}", p2Visit).cookie(s2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BOOKED"))
                .andExpect(jsonPath("$.startAt").value("2027-06-14T09:00:00+05:30"));
        mvc.perform(get("/api/v1/appointments").cookie(s2)).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void patientCannotUseStaffOrDoctorRoutes() throws Exception {
        Cookie s1 = login(a.id(), "P001");
        mvc.perform(as(s1, put("/api/v1/doctors/{id}/schedule", rao.profileId())).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/doctors/{id}/schedule", rao.profileId()).cookie(s1)).andExpect(status().isForbidden());
        mvc.perform(as(s1, post("/api/v1/specialties")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Cardiology\"}")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/patients").param("q", "P").cookie(s1)).andExpect(status().isForbidden());
        assertThat(jdbc.sql("SELECT count(*) FROM schedule_rule WHERE doctor_id = ?").param(rao.profileId())
                .query(Long.class).single()).isZero();
    }

    @Test
    void doctorCannotChangeAColleaguesScheduleOrSeeTheirVisits() throws Exception {
        Cookie sRao = login(a.id(), "rao");
        mvc.perform(as(sRao, put("/api/v1/doctors/{id}/schedule", iyer.profileId())).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/doctors/{id}/schedule", iyer.profileId()).cookie(sRao)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/doctors/{id}/slots", iyer.profileId()).param("date", "2027-06-14").cookie(sRao))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/appointments/{id}", p2Visit).cookie(sRao)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/slots").cookie(sRao)).andExpect(status().isForbidden()); // roster only
        assertThat(jdbc.sql("SELECT schedule_version FROM doctor WHERE id = ?").param(iyer.profileId())
                .query(Integer.class).single()).isZero();

        // but Dr Rao can publish their own hours
        mvc.perform(as(sRao, put("/api/v1/doctors/{id}/schedule", rao.profileId())).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE))
                .andExpect(status().isOk());
    }

    @Test
    void nothingLeaksAcrossWorkspaces() throws Exception {
        Cookie adminB = login(b.id(), "reception");
        Cookie patientB = login(b.id(), "P001");

        mvc.perform(get("/api/v1/appointments/{id}", p2Visit).cookie(adminB)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/appointments").param("patientId", p2.profileId().toString()).cookie(adminB))
                .andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/doctors/{id}", rao.profileId()).cookie(adminB)).andExpect(status().isNotFound());
        mvc.perform(as(adminB, put("/api/v1/doctors/{id}/schedule", rao.profileId())).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE))
                .andExpect(status().isNotFound());
        mvc.perform(as(adminB, patch("/api/v1/doctors/{id}", rao.profileId()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"displayName\":\"Changed\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/doctors").cookie(adminB)).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/admin/patients").param("q", "P00").cookie(adminB))
                .andExpect(jsonPath("$", hasSize(1))); // only workspace B's own P001
        mvc.perform(get("/api/v1/slots").param("doctorId", iyer.profileId().toString()).cookie(patientB))
                .andExpect(jsonPath("$.items", hasSize(0)));

        assertThat(jdbc.sql("SELECT display_name FROM doctor WHERE id = ?").param(rao.profileId())
                .query(String.class).single()).isEqualTo("Dr Rao");
        assertThat(jdbc.sql("SELECT schedule_version FROM doctor WHERE id = ?").param(rao.profileId())
                .query(Integer.class).single()).isZero();
    }

    @Test
    void staffActionRecordsTheStaffIdentity() throws Exception {
        Cookie admin = login(a.id(), "reception");
        mvc.perform(as(admin, put("/api/v1/doctors/{id}/schedule", iyer.profileId())).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE))
                .andExpect(status().isOk());
        UUID actor = jdbc.sql("""
                SELECT actor_id FROM decision_event WHERE entity_id = ? AND event = 'SCHEDULE_PUBLISHED'""")
                .param(iyer.profileId()).query(UUID.class).single();
        assertThat(actor).isEqualTo(adminA.userId());
    }

    @Test
    void registrationNeverAcceptsARole() throws Exception {
        mvc.perform(post("/api/v1/patients").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"alias\":\"sneaky\",\"password\":\"long-enough-1\",\"role\":\"ADMIN\",\"clinicId\":\"%s\"}"
                                .formatted(a.id())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("PATIENT"));
        assertThat(jdbc.sql("SELECT role FROM user_account WHERE clinic_id = ? AND login = 'sneaky'").param(a.id())
                .query(String.class).single()).isEqualTo("PATIENT");

        mvc.perform(post("/api/v1/patients").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"alias\":\"SNEAKY\",\"password\":\"long-enough-1\",\"clinicId\":\"%s\"}".formatted(a.id())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALIAS_TAKEN"));
    }

    @Test
    void sessionsAndCsrfAreRequired() throws Exception {
        mvc.perform(get("/api/v1/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        Cookie s1 = login(a.id(), "P001");
        mvc.perform(get("/api/v1/me").cookie(s1)).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("PATIENT"))
                .andExpect(jsonPath("$.profile.alias").value("P001"));
        // a browser write without the CSRF token is refused
        mvc.perform(post("/api/v1/doctors/{id}/schedule/preview", rao.profileId()).cookie(s1)
                .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE)).andExpect(status().isForbidden());
        // logging out ends the session
        mvc.perform(as(s1, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/session")))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/me").cookie(s1)).andExpect(status().isUnauthorized());
    }

    @Test
    void repeatedFailedLoginsLockTheAccount() throws Exception {
        String wrong = "{\"login\":\"P001\",\"password\":\"wrong-password\",\"clinicId\":\"%s\"}".formatted(a.id());
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/v1/session").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(wrong))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/v1/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\":\"P001\",\"password\":\"%s\",\"clinicId\":\"%s\"}"
                                .formatted(Fixtures.PASSWORD, a.id())))
                .andExpect(status().isTooManyRequests());
        clock.advance(java.time.Duration.ofMinutes(6));
        login(a.id(), "P001");
    }
}
