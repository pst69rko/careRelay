package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.carerelay.support.ClinicFirstTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** T16: visits of 1 hour and 1½ hours on half-hour times (ADR 0014). Joined times behave as one and fall apart again. */
class T16VisitLengthTest extends ClinicFirstTest {

    private List<String> starts(int minutes) throws Exception {
        List<String> all = read(getJson(desk, "/api/v1/slots?date=2027-06-11&minutes=" + minutes), "$.items[*].startAt");
        return all.stream().map(s -> s.substring(11, 16)).toList();
    }

    private MvcResult book(UUID slot, UUID patient, int minutes) throws Exception {
        return postJson(desk, "/api/v1/admin/bookings", key(),
                "{\"slotId\":\"%s\",\"patientId\":\"%s\",\"purpose\":\"Check-up\",\"minutes\":%d}".formatted(slot, patient, minutes));
    }

    @Test
    void onlyTimesThatFitAreOfferedAndTheWholeStretchIsTaken() throws Exception {
        UUID nine = slot(ist(2027, 6, 11, 9, 0));
        UUID half = slot(ist(2027, 6, 11, 9, 30));
        UUID ten = slot(ist(2027, 6, 11, 10, 0));
        slot(ist(2027, 6, 11, 11, 0)); // after a gap
        assertThat(starts(30)).containsExactly("09:00", "09:30", "10:00", "11:00");
        assertThat(starts(60)).containsExactly("09:00", "09:30");
        assertThat(starts(90)).containsExactly("09:00");
        assertThat((List<Integer>) read(getJson(desk, "/api/v1/slots/days?minutes=90"), "$[*].free")).containsExactly(1);

        MvcResult booked = book(half, patient("Long Test", number()), 60);
        assertThat(status(booked)).as(body(booked)).isEqualTo(201);
        assertThat((String) read(booked, "$.endAt")).startsWith("2027-06-11T10:30");
        assertThat(starts(30)).containsExactly("09:00", "11:00");
        assertThat(status(book(ten, patient("Late Test", number()), 30))).as("part of the longer visit").isEqualTo(409);
        assertThat(status(book(nine, patient("Late Test", number()), 60))).as("no room").isEqualTo(409);

        // the board shows one visit of an hour
        MvcResult board = getJson(desk, "/api/v1/admin/board?date=2027-06-11");
        assertThat((Integer) read(board, "$.doctors[0].items.length()")).isEqualTo(3);

        // cancelled with nobody waiting: two half hours again
        postJson(desk, "/api/v1/appointments/" + uuid(booked, "$.appointmentId") + "/cancel", key(), "{\"reasonCode\":\"PATIENT_OTHER\"}");
        dispatcher.runUntilIdle(20);
        assertThat(starts(30)).containsExactly("09:00", "09:30", "10:00", "11:00");
        assertIntegrity(desk);
    }

    @Test
    void aFailedBookingLeavesNothingJoined() throws Exception {
        UUID nine = slot(ist(2027, 6, 11, 9, 0));
        slot(ist(2027, 6, 11, 9, 30));
        UUID p = patient("Busy Test", number());
        assertThat(status(book(nine, p, 60))).isEqualTo(201);
        // the same patient at an overlapping time of another doctor
        var iyer = fx.doctor(c, "iyer", "Dr Iyer");
        UUID other = fx.slot(c, iyer.profileId(), ist(2027, 6, 11, 9, 0), ist(2027, 6, 11, 9, 30), "AVAILABLE");
        fx.slot(c, iyer.profileId(), ist(2027, 6, 11, 9, 30), ist(2027, 6, 11, 10, 0), "AVAILABLE");
        assertThat(status(book(other, p, 60))).isEqualTo(409);
        assertThat(count("SELECT count(*) FROM slot WHERE doctor_id = ? AND status = 'AVAILABLE' AND own_end_at IS NULL",
                iyer.profileId())).isEqualTo(2);
    }

    @Test
    void aLongVisitKeepsItsLengthWhenMovedAndAnExpiredHoldFallsApart() throws Exception {
        UUID nine = slot(ist(2027, 6, 11, 9, 0));
        slot(ist(2027, 6, 11, 9, 30));
        UUID two = slot(ist(2027, 6, 11, 14, 0));
        slot(ist(2027, 6, 11, 14, 30));
        UUID lone = slot(ist(2027, 6, 11, 16, 0));
        UUID p = patient("Moves Test", number());
        UUID visit = uuid(book(nine, p, 60), "$.appointmentId");
        String move = "{\"slotId\":\"%s\",\"patientId\":\"" + p + "\",\"priorVisitId\":\"" + visit + "\"}";
        assertThat(status(postJson(desk, "/api/v1/holds", key(), move.formatted(lone)))).as("too short").isEqualTo(409);
        assertThat(status(postJson(desk, "/api/v1/holds", key(), move.formatted(two)))).isEqualTo(201);
        assertThat(starts(30)).containsExactly("16:00");
        clock.set(T0.plusSeconds(301));
        expirer.expireDue();
        assertThat(starts(30)).as("the hold ended").containsExactly("14:00", "14:30", "16:00");
        MvcResult hold = postJson(desk, "/api/v1/holds", key(), move.formatted(two));
        MvcResult moved = postJson(desk, "/api/v1/holds/" + uuid(hold, "$.holdId") + "/confirm", key(), null);
        assertThat((String) read(moved, "$.endAt")).startsWith("2027-06-11T15:00");
        assertIntegrity(desk);
    }
}
