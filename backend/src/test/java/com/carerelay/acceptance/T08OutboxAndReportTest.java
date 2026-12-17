package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.carerelay.common.outbox.OutboxJob;
import com.carerelay.support.Fixtures;
import com.carerelay.support.FlowTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * T08 (BR09): a worker that dies after claiming a job does not lose or duplicate the message; an offer that
 * expired while the worker was down is never delivered; the spec 18 example gives 70% and 55%.
 */
class T08OutboxAndReportTest extends FlowTest {
    @BeforeEach
    void setUp() {
        baseClinic();
    }

    long inbox(Fixtures.Account who, String kind) {
        return count("SELECT count(*) FROM inbox_item WHERE recipient_id = ? AND kind = ?", who.userId(), kind);
    }

    @Test
    void restartAfterClaimDeliversTheConfirmationExactlyOnce() throws Exception {
        dispatcher.runUntilIdle(100);
        Fixtures.Account p = fx.patient(c, "P001");
        book(login(c.id(), "P001"), slot(ist(2027, 6, 14, 9, 0)), null);

        List<OutboxJob> claimed = dispatcher.claim(); // the worker claims ... and "crashes" before running
        assertThat(claimed).anyMatch(j -> j.eventType().equals("BOOKING_CONFIRMED"));
        dispatcher.runUntilIdle(5);                    // a new worker: the lease is still held
        assertThat(inbox(p, "BOOKING_CONFIRMED")).isZero();

        clock.advance(Duration.ofSeconds(31));         // lease (30 s) runs out
        dispatcher.runUntilIdle(5);
        assertThat(inbox(p, "BOOKING_CONFIRMED")).isEqualTo(1);
        claimed.forEach(dispatcher::run);              // the old worker wakes up late: nothing happens
        dispatcher.runUntilIdle(5);
        assertThat(inbox(p, "BOOKING_CONFIRMED")).isEqualTo(1);
    }

    @Test
    void anOfferThatExpiredWhileTheWorkerWasDownIsNeverDelivered() throws Exception {
        dispatcher.runUntilIdle(100); // drain other tests' backlog so the claim below sees this test's jobs
        Fixtures.Account x = fx.patient(c, "PX");
        Fixtures.Account w = fx.patient(c, "PW");
        UUID s = slot(ist(2027, 6, 14, 9, 0));
        UUID visit = fx.book(c, s, x);
        postJson(login(c.id(), "PW"), "/api/v1/waitlist", key(), ("{\"doctorId\":\"%s\",\"dateRange\":"
                + "{\"from\":\"2027-06-10\",\"to\":\"2027-06-30\"}}").formatted(rao.profileId()));
        postJson(login(c.id(), "PX"), "/api/v1/appointments/" + visit + "/cancel", key(),
                "{\"reasonCode\":\"PATIENT_OTHER\"}");
        // run only the recovery step; the offer notification job stays queued
        dispatcher.claim().stream().filter(j -> j.eventType().equals("RECOVERY_NEXT")).forEach(dispatcher::run);
        assertThat(count("SELECT count(*) FROM offer WHERE patient_id = ? AND status = 'PENDING'", w.profileId()))
                .isEqualTo(1);
        clock.advance(Duration.ofMinutes(11));         // worker down for 11 minutes: the offer expires
        expirer.expireDue();
        dispatcher.runUntilIdle(10);
        assertThat(inbox(w, "OFFER_CREATED")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_job WHERE clinic_id = ? AND event_type = 'OFFER_CREATED' "
                + "AND status = 'SKIPPED'", c.id())).isEqualTo(1);
        assertIntegrity(login(c.id(), "reception"));
    }

    /** Spec 18 worked example: 20 cancelled times, 14 replaced, 11 completed, 2 missed, 1 unknown. */
    @Test
    void reportMatchesTheWorkedExample() throws Exception {
        int ref = 0;
        for (int i = 0; i < 20; i++) {
            Instant start = ist(2027, 6, 1 + i % 9, 9, 0).plusSeconds(1800L * (i / 9));
            Fixtures.Account original = fx.patient(c, "O%02d".formatted(i));
            UUID s = fx.slot(c, rao.profileId(), start, start.plusSeconds(1800), i < 14 ? "BOOKED" : "AVAILABLE");
            UUID cancelled = visit(s, original, "CANCELLED_PATIENT", start.minus(Duration.ofDays(3)), ref++);
            Instant opened = start.minus(Duration.ofDays(1));
            UUID filled = null;
            if (i < 14) {
                String st = i < 11 ? "COMPLETED" : i < 13 ? "NO_SHOW" : "BOOKED";
                filled = visit(s, fx.patient(c, "R%02d".formatted(i)), st, opened.plus(Duration.ofHours(1)), ref++);
            }
            jdbc.sql("""
                    INSERT INTO vacancy (clinic_id, slot_id, source_visit_id, cause, status, filled_visit_id,
                      filled_channel, opened_at) VALUES (?, ?, ?, 'PATIENT_CANCEL', ?, ?, ?, ?)""")
                    .params(c.id(), s, cancelled, filled == null ? "UNFILLED" : "FILLED", filled,
                            filled == null ? null : i % 2 == 0 ? "WAITLIST" : "PUBLIC", Timestamp.from(opened))
                    .update();
        }
        MvcResult r = getJson(login(c.id(), "reception"), "/api/v1/reports/clinic?from=2027-06-01&to=2027-06-09");
        assertThat(status(r)).as(body(r)).isEqualTo(200);
        assertThat((Integer) read(r, "$.bookingRecovery.numerator")).isEqualTo(14);
        assertThat((Integer) read(r, "$.bookingRecovery.denominator")).isEqualTo(20);
        assertThat((Double) read(r, "$.bookingRecovery.percent")).isEqualTo(70.0);
        assertThat((Integer) read(r, "$.attendedRecovery.numerator")).isEqualTo(11);
        assertThat((Double) read(r, "$.attendedRecovery.percent")).isEqualTo(55.0);
        assertThat((Integer) read(r, "$.replacementOutcomes.missed")).isEqualTo(2);
        assertThat((Integer) read(r, "$.replacementOutcomes.unknown")).isEqualTo(1);
    }

    UUID visit(UUID slot, Fixtures.Account p, String status, Instant created, int ref) {
        return jdbc.sql("""
                INSERT INTO appointment (clinic_id, slot_id, patient_id, doctor_id, start_at, end_at, status,
                  reference_code, booked_by, booking_channel, created_at)
                SELECT s.clinic_id, s.id, ?, s.doctor_id, s.start_at, s.end_at, ?, ?, ?, 'SELF', ?
                FROM slot s WHERE s.id = ? RETURNING id""")
                .params(p.profileId(), status, "CR-T8%02d-XX".formatted(ref), p.userId(), Timestamp.from(created),
                        slot)
                .query(UUID.class).single();
    }
}
