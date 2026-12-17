package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.carerelay.support.Fixtures;
import com.carerelay.support.FlowTest;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * T04 (BR04, BR05): a hold fails at its exact expiry instant; a cancellation racing a move leaves exactly one
 * consistent outcome; a failure between closing the old visit and creating the new one rolls everything back.
 */
class T04MoveCancelExpiryTest extends FlowTest {
    Fixtures.Account p;
    Auth patient;
    UUID oldSlot;
    UUID newSlot;

    @BeforeEach
    void setUp() throws Exception {
        baseClinic();
        p = fx.patient(c, "P001");
        patient = login(c.id(), "P001");
        oldSlot = slot(ist(2027, 6, 24, 12, 0));
        newSlot = slot(ist(2027, 6, 14, 9, 0));
    }

    @Test
    void confirmAtTheExactExpiryInstantFails() throws Exception {
        MvcResult hold = postJson(patient, "/api/v1/holds", key(), "{\"slotId\":\"%s\"}".formatted(newSlot));
        assertThat((String) read(hold, "$.expiresAt")).startsWith("2027-06-10T10:05");
        clock.advance(Duration.ofMinutes(5)); // exactly expiresAt
        MvcResult r = postJson(patient, "/api/v1/holds/" + read(hold, "$.holdId") + "/confirm", key(), null);
        assertThat(status(r)).isEqualTo(409);
        assertThat((String) read(r, "$.code")).isEqualTo("HOLD_EXPIRED");
        assertThat(count("SELECT count(*) FROM appointment WHERE patient_id = ?", p.profileId())).isZero();
        // the expirer releases it; the slot is bookable again
        expirer.expireDue();
        assertThat(slotStatus(newSlot)).isEqualTo("AVAILABLE");
    }

    @Test
    void oneSecondBeforeExpiryStillConfirms() throws Exception {
        MvcResult hold = postJson(patient, "/api/v1/holds", key(), "{\"slotId\":\"%s\"}".formatted(newSlot));
        clock.advance(Duration.ofMinutes(5).minusSeconds(1));
        assertThat(status(postJson(patient, "/api/v1/holds/" + read(hold, "$.holdId") + "/confirm", key(), null)))
                .isEqualTo(201);
    }

    @Test
    void moveKeepsTheOldVisitUntilConfirmThenMovesIt() throws Exception {
        UUID old = book(patient, oldSlot, null);
        MvcResult hold = postJson(patient, "/api/v1/holds", key(),
                "{\"slotId\":\"%s\",\"priorVisitId\":\"%s\"}".formatted(newSlot, old));
        assertThat(status(hold)).isEqualTo(201);
        assertThat(visitStatus(old)).isEqualTo("BOOKED"); // nothing changes until confirm
        MvcResult ok = postJson(patient, "/api/v1/holds/" + read(hold, "$.holdId") + "/confirm", key(), null);
        assertThat(status(ok)).isEqualTo(201);
        UUID successor = uuid(ok, "$.appointmentId");
        assertThat(visitStatus(old)).isEqualTo("MOVED");
        assertThat(visitStatus(successor)).isEqualTo("BOOKED");
        assertThat(jdbc.sql("SELECT prior_id FROM appointment WHERE id = ?").param(successor).query(UUID.class)
                .single()).isEqualTo(old);
        // a self-service move frees the old time into manual REVIEW (moves never auto-offer)
        assertThat(slotStatus(oldSlot)).isEqualTo("REVIEW");
        assertIntegrity(login(c.id(), "reception"));
    }

    @Test
    void cancellationRacingAMoveLeavesOneConsistentOutcome() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID from = slot(ist(2027, 6, 25 + (round % 3), 9 + round, 0));
            UUID to = slot(ist(2027, 6, 15 + round, 9, 0));
            UUID visit = book(patient, from, null);
            MvcResult hold = postJson(patient, "/api/v1/holds", key(),
                    "{\"slotId\":\"%s\",\"priorVisitId\":\"%s\"}".formatted(to, visit));
            String confirmUrl = "/api/v1/holds/" + read(hold, "$.holdId") + "/confirm";
            CountDownLatch go = new CountDownLatch(1);
            CompletableFuture<Integer> move = CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                    return status(postJson(patient, confirmUrl, key(), null));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            CompletableFuture<Integer> cancel = CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                    return status(postJson(patient, "/api/v1/appointments/" + visit + "/cancel", key(),
                            "{\"reasonCode\":\"PATIENT_CONFLICT\"}"));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            go.countDown();
            int m = move.get();
            int cn = cancel.get();
            assertThat(m == 201 ^ cn == 200).as("exactly one wins (move %s, cancel %s)", m, cn).isTrue();
            if (m == 201) {
                assertThat(visitStatus(visit)).isEqualTo("MOVED");
            } else {
                assertThat(visitStatus(visit)).isEqualTo("CANCELLED_PATIENT");
                // the move hold bound to the cancelled visit was closed with it
                assertThat(count("SELECT count(*) FROM reservation WHERE prior_visit_id = ? AND state = 'ACTIVE'",
                        visit)).isZero();
                assertThat(slotStatus(to)).isEqualTo("AVAILABLE");
            }
            // clean up so the next round's patient has no overlapping booking
            jdbc.sql("UPDATE slot SET status = 'AVAILABLE' WHERE id IN (SELECT slot_id FROM appointment "
                    + "WHERE patient_id = ? AND status = 'BOOKED')").param(p.profileId()).update();
            jdbc.sql("UPDATE appointment SET status = 'CANCELLED_PATIENT' WHERE patient_id = ? AND status = 'BOOKED'")
                    .param(p.profileId()).update();
        }
        assertIntegrity(login(c.id(), "reception"));
    }

    @Test
    void failureBetweenClosingTheOldVisitAndCreatingTheNewOneRollsBackEverything() throws Exception {
        UUID old = book(patient, oldSlot, null);
        MvcResult hold = postJson(patient, "/api/v1/holds", key(),
                "{\"slotId\":\"%s\",\"priorVisitId\":\"%s\"}".formatted(newSlot, old));
        UUID holdId = uuid(hold, "$.holdId");
        // inject the failure: the successor INSERT fails inside the same transaction
        jdbc.sql("""
                CREATE OR REPLACE FUNCTION t04_fail() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'injected failure'; END $$""").update();
        jdbc.sql("""
                CREATE TRIGGER t04_fail BEFORE INSERT ON appointment FOR EACH ROW
                WHEN (NEW.prior_id = '%s') EXECUTE FUNCTION t04_fail()""".formatted(old)).update();
        try {
            MvcResult r = postJson(patient, "/api/v1/holds/" + holdId + "/confirm", key(), null);
            assertThat(status(r)).isEqualTo(500);
        } finally {
            jdbc.sql("DROP TRIGGER t04_fail ON appointment").update();
        }
        assertThat(visitStatus(old)).isEqualTo("BOOKED");
        assertThat(slotStatus(oldSlot)).isEqualTo("BOOKED");
        assertThat(slotStatus(newSlot)).isEqualTo("HELD");
        assertThat(jdbc.sql("SELECT state FROM reservation WHERE id = ?").param(holdId).query(String.class).single())
                .isEqualTo("ACTIVE");
        assertThat(count("SELECT count(*) FROM appointment WHERE prior_id = ?", old)).isZero();
        // and the same hold can still be confirmed once the fault is gone
        assertThat(status(postJson(patient, "/api/v1/holds/" + holdId + "/confirm", key(), null))).isEqualTo(201);
        assertIntegrity(login(c.id(), "reception"));
    }
}
