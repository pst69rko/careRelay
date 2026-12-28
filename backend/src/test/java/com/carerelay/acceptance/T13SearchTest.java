package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.carerelay.support.FlowTest;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** T13: anyone can find a doctor by name, specialty or clinic, without signing in. */
class T13SearchTest extends FlowTest {
    String city;
    UUID clinic;

    @BeforeEach
    void searchableClinic() {
        baseClinic();
        clinic = c.id();
        city = "City" + UUID.randomUUID();
        jdbc.sql("UPDATE clinic SET name = 'Riverside Hospital', city = ? WHERE id = ?").params(city, clinic).update();
        jdbc.sql("UPDATE specialty s SET name = 'Orthopedics', catalogue_id = g.id FROM specialty_catalogue g "
                + "WHERE g.name = 'Orthopedics' AND s.clinic_id = ?").param(clinic).update();
        jdbc.sql("""
                INSERT INTO schedule_rule (clinic_id, doctor_id, weekday, local_start, local_end, effective_from, revision)
                VALUES (?, ?, 1, '09:00', '12:00', '2027-01-01', 1)""").params(clinic, rao.profileId()).update();
        slot(ist(2027, 6, 11, 9, 0));
    }

    List<String> matched(String q) throws Exception {
        var r = mvc.perform(get("/api/v1/public/search").param("q", q).param("city", city)).andReturn();
        assertThat(status(r)).isEqualTo(200);
        return JsonPath.read(body(r), "$.doctors[*].matched");
    }

    @Test
    void findsByDoctorSpecialtyAndClinicWithTypingMistakes() throws Exception {
        assertThat(matched("rao")).containsExactly("DOCTOR");
        assertThat(matched("Dr. Rao")).containsExactly("DOCTOR");
        for (String q : List.of("orthopedic", "orthopaedics", "ortho", "bone doctor", "orthopedik")) {
            assertThat(matched(q)).as(q).containsExactly("SPECIALTY");
        }
        assertThat(matched("riverside")).containsExactly("CLINIC");
        assertThat(matched("rivreside hospital")).containsExactly("CLINIC");
        assertThat(matched("dentist")).isEmpty();
        assertThat(matched("' OR 1=1 --")).isEmpty();
        assertThat(matched("%")).isEmpty();
        var r = mvc.perform(get("/api/v1/public/search").param("q", "rao").param("city", city)).andReturn();
        assertThat(body(r)).contains("Riverside Hospital", "Orthopedics", "2027-06-11T09:00");
    }

    @Test
    void suspendedClinicsAndIdleDoctorsAreHidden() throws Exception {
        jdbc.sql("UPDATE schedule_rule SET active = false WHERE clinic_id = ?").param(clinic).update();
        assertThat(matched("rao")).isEmpty();
        jdbc.sql("UPDATE schedule_rule SET active = true WHERE clinic_id = ?").param(clinic).update();
        jdbc.sql("UPDATE clinic SET status = 'SUSPENDED' WHERE id = ?").param(clinic).update();
        assertThat(matched("rao")).isEmpty();
        assertThat(status(mvc.perform(get("/api/v1/public/clinics/" + clinic)).andReturn())).isEqualTo(404);
    }
}
