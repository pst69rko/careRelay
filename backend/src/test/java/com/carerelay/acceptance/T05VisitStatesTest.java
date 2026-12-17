package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.carerelay.support.FlowTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** T05 (BR06): the visit state machine enforces order, roles and time guards. */
class T05VisitStatesTest extends FlowTest {
    UUID visit;
    Auth staff;
    Auth doctor;

    @BeforeEach
    void setUp() throws Exception {
        baseClinic();
        fx.patient(c, "P001");
        UUID s = slot(ist(2027, 6, 10, 11, 0));
        visit = book(login(c.id(), "P001"), s, null);
        staff = login(c.id(), "reception");
        doctor = login(c.id(), "rao");
    }

    MvcResult move(Auth who, String target) throws Exception {
        return postJson(who, "/api/v1/appointments/" + visit + "/transition", null,
                "{\"targetState\":\"%s\"}".formatted(target));
    }

    @Test
    void completionBeforeCheckInIsRejected() throws Exception {
        MvcResult r = move(doctor, "COMPLETED");
        assertThat(status(r)).isEqualTo(409);
        assertThat((String) read(r, "$.code")).isEqualTo("INVALID_TRANSITION");
        assertThat(visitStatus(visit)).isEqualTo("BOOKED");
    }

    @Test
    void arrivalAndCompletionPathSucceeds() throws Exception {
        // check-in opens 30 minutes before 11:00
        assertThat(status(move(staff, "CHECKED_IN"))).isEqualTo(409);
        clock.set(ist(2027, 6, 10, 10, 30));
        staff = login(c.id(), "reception");
        doctor = login(c.id(), "rao");
        assertThat(status(move(doctor, "CHECKED_IN"))).isEqualTo(403); // reception's job
        assertThat(status(move(staff, "CHECKED_IN"))).isEqualTo(200);
        assertThat(status(move(staff, "IN_PROGRESS"))).isEqualTo(403); // the doctor starts the visit
        assertThat(status(move(doctor, "IN_PROGRESS"))).isEqualTo(200);
        assertThat(status(move(doctor, "COMPLETED"))).isEqualTo(200);
        assertThat(visitStatus(visit)).isEqualTo("COMPLETED");
        assertThat(count("SELECT count(*) FROM decision_event WHERE entity_id = ?", visit)).isGreaterThanOrEqualTo(4);
    }

    @Test
    void prematureNoShowIsRejectedAndUnresolvedVisitStaysUnknown() throws Exception {
        assertThat(status(move(staff, "NO_SHOW"))).isEqualTo(409);
        clock.set(ist(2027, 6, 10, 11, 31)); // after the scheduled end, nobody recorded anything
        staff = login(c.id(), "reception");
        assertThat(visitStatus(visit)).isEqualTo("BOOKED"); // never auto-completed or auto-missed
        MvcResult report = getJson(staff, "/api/v1/reports/clinic?from=2027-06-10&to=2027-06-10");
        assertThat(status(report)).isEqualTo(200);
        assertThat(status(move(staff, "NO_SHOW"))).isEqualTo(200);
        assertThat(visitStatus(visit)).isEqualTo("NO_SHOW");
    }

    @Test
    void patientCannotDriveTransitions() throws Exception {
        assertThat(status(move(login(c.id(), "P001"), "CHECKED_IN"))).isEqualTo(403);
    }
}
