package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.carerelay.support.FlowTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * T07 (BR08): blocking two days that contain 25 future visits opens exactly 25 cases, leaves zero bookable
 * blocked slots and sends no waiting-list offer for a blocked time; repeating the request changes nothing.
 */
class T07AbsenceCasesTest extends FlowTest {
    Auth staff;

    @BeforeEach
    void setUp() throws Exception {
        baseClinic();
        // 14 June: 13 visits 09:00-15:30; 15 June: 12 visits; plus 6 free slots in the range
        int n = 0;
        for (int day = 14; day <= 15; day++) {
            for (int i = 0; i < 16; i++) {
                Instant start = ist(2027, 6, day, 9, 0).plusSeconds(1800L * i);
                UUID s = slot(start);
                if (n < 25 && i < (day == 14 ? 13 : 12)) {
                    fx.book(c, s, fx.patient(c, "A%02d".formatted(n)));
                    n++;
                }
            }
        }
        // a waiting patient who would love one of those days
        fx.patient(c, "W01");
        Auth w = login(c.id(), "W01");
        postJson(w, "/api/v1/waitlist", key(), ("{\"doctorId\":\"%s\",\"dateRange\":{\"from\":\"2027-06-14\","
                + "\"to\":\"2027-06-15\"}}").formatted(rao.profileId()));
        staff = login(c.id(), "reception");
    }

    String absence() {
        return """
                {"doctorId":"%s","from":"2027-06-14T00:00:00+05:30","to":"2027-06-16T00:00:00+05:30",
                 "reasonCode":"DOCTOR_LEAVE"}""".formatted(rao.profileId());
    }

    @Test
    void twentyFiveVisitsBecomeTwentyFiveCasesAndRepeatIsIdempotent() throws Exception {
        MvcResult preview = postJson(staff, "/api/v1/absences/preview", null, absence());
        assertThat(status(preview)).as(body(preview)).isEqualTo(200);
        assertThat((Integer) read(preview, "$.visits.length()")).isEqualTo(25);

        MvcResult first = postJson(staff, "/api/v1/absences", "abs-1", absence());
        assertThat(status(first)).as(body(first)).isEqualTo(201);
        assertThat((Integer) read(first, "$.casesCreated")).isEqualTo(25);
        // same key: replay; new key, same doctor and interval: same absence, nothing new
        assertThat(status(postJson(staff, "/api/v1/absences", "abs-1", absence()))).isEqualTo(201);
        MvcResult again = postJson(staff, "/api/v1/absences", "abs-2", absence());
        assertThat(status(again)).isIn(200, 201);
        assertThat((String) read(again, "$.absenceId")).isEqualTo(read(first, "$.absenceId"));

        assertThat(count("SELECT count(*) FROM disruption_case WHERE clinic_id = ? AND status = 'OPEN'", c.id()))
                .isEqualTo(25);
        assertThat(count("SELECT count(*) FROM appointment WHERE clinic_id = ? AND status = 'DISRUPTED'", c.id()))
                .isEqualTo(25);
        assertThat(count("""
                SELECT count(*) FROM slot WHERE clinic_id = ? AND status IN ('AVAILABLE','RECOVERY','OFFERED','HELD')
                AND start_at >= ? AND start_at < ?""", c.id(), java.sql.Timestamp.from(ist(2027, 6, 14, 0, 0)),
                java.sql.Timestamp.from(ist(2027, 6, 16, 0, 0)))).isZero();
        dispatcher.runUntilIdle(20);
        assertThat(count("SELECT count(*) FROM offer WHERE clinic_id = ?", c.id())).isZero();
        // the public search shows nothing on those days
        MvcResult search = getJson(login(c.id(), "W01"),
                "/api/v1/slots?doctorId=" + rao.profileId() + "&date=2027-06-14");
        assertThat((Integer) read(search, "$.items.length()")).isZero();
        // each affected patient is told once
        assertThat(count("SELECT count(*) FROM inbox_item WHERE clinic_id = ? AND kind = 'VISIT_DISRUPTED'", c.id()))
                .isEqualTo(25);

        MvcResult cases = getJson(staff, "/api/v1/cases");
        assertThat(status(cases)).isEqualTo(200);
        assertIntegrity(staff);
    }

    @Test
    void liftingWithOpenCasesIsRefused() throws Exception {
        MvcResult created = postJson(staff, "/api/v1/absences", key(), absence());
        MvcResult lift = postJson(staff, "/api/v1/absences/" + read(created, "$.absenceId") + "/lift", key(), null);
        assertThat(status(lift)).isEqualTo(409);
        assertThat((String) read(lift, "$.code")).isEqualTo("OPEN_CASES_REMAIN");
    }

    @Test
    void doctorCannotBlockAColleaguesTime() throws Exception {
        fx.doctor(c, "iyer", "Dr Iyer");
        MvcResult r = postJson(login(c.id(), "iyer"), "/api/v1/absences", key(), absence());
        assertThat(status(r)).isIn(403, 404);
        assertThat(count("SELECT count(*) FROM absence WHERE clinic_id = ?", c.id())).isZero();
    }
}
