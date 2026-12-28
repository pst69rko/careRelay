package com.carerelay.demo;

import com.carerelay.booking.BookingService;
import com.carerelay.booking.BookingService.HoldRequest;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.Role;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.WaitlistService;
import com.carerelay.waitlist.WaitlistService.JoinRequest;
import com.carerelay.waitlist.WaitlistService.Window;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A working day at the demo hospital: today and the next day it is open. What already happened is written down as
 * history; everything still to come goes through the same services as a real booking, so messages, reminders and the
 * audit trail are there too.
 */
@Component
@ConditionalOnProperty(prefix = "carerelay.demo", name = "enabled", havingValue = "true")
class DemoDay {
    private static final Logger log = LoggerFactory.getLogger(DemoDay.class);

    private record Visit(String doctor, String at, int minutes, String alias, String purpose) {}

    private static final List<Visit> FIRST = List.of(
            new Visit("Dr Rao", "09:00", 30, "P005", "Follow-up after fever"), new Visit("Dr Rao", "09:30", 30, "P002", "Back pain"),
            new Visit("Dr Rao", "10:30", 30, "P001", "Blood pressure check"), new Visit("Dr Rao", "11:00", 30, "P004", "Annual check-up"),
            new Visit("Dr Rao", "14:30", 60, "P006", "First visit"), new Visit("Dr Rao", "16:00", 30, "P013", "Test results"),
            new Visit("Dr Iyer", "09:30", 30, "P003", "Acne treatment"), new Visit("Dr Iyer", "11:30", 30, "P014", "Skin rash"),
            new Visit("Dr Iyer", "14:00", 30, "P007", "Mole check"), new Visit("Dr Iyer", "15:30", 60, "P015", "Allergy tests"),
            new Visit("Dr Menon", "09:00", 60, "P008", "Diabetes review"), new Visit("Dr Menon", "11:00", 30, "P016", "Cough"),
            new Visit("Dr Menon", "15:00", 30, "P017", "Chest pain, follow-up"), new Visit("Dr Menon", "16:30", 30, "P018", "Fever"),
            new Visit("Dr Bose", "09:00", 30, "P009", "Knee pain"), new Visit("Dr Bose", "10:30", 90, "P010", "Plaster change"),
            new Visit("Dr Bose", "14:00", 60, "P019", "Shoulder injury"), new Visit("Dr Bose", "16:00", 30, "P020", "Ankle sprain"),
            new Visit("Dr Thomas", "09:30", 30, "P011", "Vaccination"), new Visit("Dr Thomas", "11:00", 30, "P021", "Ear pain"),
            new Visit("Dr Thomas", "14:30", 30, "P012", "Growth check"), new Visit("Dr Thomas", "15:00", 30, "P022", "Vaccination"));

    private static final List<Visit> SECOND = List.of(
            new Visit("Dr Rao", "09:30", 30, "P023", "Headache"), new Visit("Dr Rao", "11:00", 30, "P024", "Blood pressure check"),
            new Visit("Dr Rao", "14:00", 30, "P003", "Tiredness"), new Visit("Dr Iyer", "10:30", 60, "P001", "Rash, follow-up"),
            new Visit("Dr Menon", "09:30", 30, "P025", "Diabetes review"), new Visit("Dr Bose", "11:00", 60, "P002", "Back pain"),
            new Visit("Dr Bose", "14:30", 30, "P026", "Wrist fracture check"), new Visit("Dr Thomas", "09:00", 30, "P027", "Vaccination"));

    /** @param from null for any time of the day */
    private record Waiting(String doctor, String alias, String purpose, LocalTime from, LocalTime to) {}

    private static final LocalTime OPEN = LocalTime.of(9, 0), NOON = LocalTime.of(13, 0), CLOSE = LocalTime.of(18, 0);
    private static final List<Waiting> WAITING = List.of(
            new Waiting("Dr Rao", "P028", "Fever since Monday", null, null), new Waiting("Dr Rao", "P029", "Test results", OPEN, NOON),
            new Waiting("Dr Rao", "P030", "Stomach pain", NOON, CLOSE), new Waiting("Dr Iyer", "P005", "Hair loss", null, null),
            new Waiting("Dr Menon", "P009", "Sugar levels", NOON, CLOSE), new Waiting("Dr Bose", "P028", "Knee pain", null, null),
            new Waiting("Dr Bose", "P008", "Back pain", OPEN, NOON), new Waiting("Dr Thomas", "P029", "Vaccination for a child", null, null));

    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final TransactionTemplate tx;
    private final BookingService booking;
    private final WaitlistService waitlist;

    DemoDay(JdbcClient jdbc, ClinicTime time, TransactionTemplate tx, BookingService booking, WaitlistService waitlist) {
        this.jdbc = jdbc;
        this.time = time;
        this.tx = tx;
        this.booking = booking;
        this.waitlist = waitlist;
    }

    /** Before the slots are generated: the part of today that is over, or going on now. */
    void past(UUID clinic) {
        LocalDate today = time.today();
        if (weekend(today)) return;
        int n = 0;
        for (Visit v : FIRST) {
            Instant start = start(today, v);
            n++;
            if (start.isAfter(time.now())) continue;
            Instant end = start.plusSeconds(v.minutes() * 60L);
            boolean over = !end.isAfter(time.now());
            jdbc.sql("""
                    WITH who AS (SELECT p.id AS patient, d.id AS doctor, d.default_location_id AS place,
                          (SELECT id FROM user_account WHERE clinic_id = :c AND role = 'ADMIN' ORDER BY created_at LIMIT 1) AS admin
                        FROM patient p JOIN doctor d ON d.clinic_id = p.clinic_id
                        WHERE p.clinic_id = :c AND p.alias = :alias AND d.display_name = :doctor),
                      s AS (INSERT INTO slot (clinic_id, doctor_id, location_id, start_at, end_at, status)
                        SELECT :c, doctor, place, :from, :to, 'BOOKED' FROM who ON CONFLICT DO NOTHING RETURNING id)
                    INSERT INTO appointment (clinic_id, slot_id, patient_id, doctor_id, start_at, end_at, status,
                      reference_code, booked_by, booking_channel, purpose, ended_at)
                    SELECT :c, s.id, patient, doctor, :from, :to, :status, :ref, admin, 'STAFF', :purpose,
                      CASE WHEN :status = 'COMPLETED' THEN CAST(:to AS timestamptz) END FROM who, s""")
                    .param("c", clinic).param("alias", v.alias()).param("doctor", v.doctor())
                    .param("from", Timestamp.from(start)).param("to", Timestamp.from(end))
                    .param("status", over ? "COMPLETED" : "BOOKED").param("ref", "CR-TODAY-%02d".formatted(n))
                    .param("purpose", v.purpose()).update();
        }
    }

    /** After the slots are generated: the rest of today, the next working day, and the people who wait. */
    void ahead(UUID clinic) {
        UUID admin = jdbc.sql("SELECT id FROM user_account WHERE clinic_id = ? AND role = 'ADMIN' ORDER BY created_at LIMIT 1")
                .param(clinic).query(UUID.class).optional().orElse(null);
        if (admin == null) return;
        Actor actor = new Actor(admin, clinic, Role.ADMIN, "demo", null, null);
        LocalDate today = time.today();
        LocalDate next = today.plusDays(1);
        while (weekend(next)) next = next.plusDays(1);
        if (!weekend(today)) for (Visit v : FIRST) book(actor, today, v);
        for (Visit v : SECOND) book(actor, next, v);
        for (Waiting w : WAITING) join(actor, today, w);
    }

    private void book(Actor actor, LocalDate day, Visit v) {
        Instant start = start(day, v);
        if (!start.isAfter(time.now())) return;
        UUID slot = jdbc.sql("""
                SELECT s.id FROM slot s JOIN doctor d ON d.id = s.doctor_id
                WHERE s.clinic_id = ? AND d.display_name = ? AND s.start_at = ? AND s.status = 'AVAILABLE'""")
                .params(actor.clinicId(), v.doctor(), Timestamp.from(start)).query(UUID.class).optional().orElse(null);
        UUID patient = patient(actor, v.alias());
        if (slot == null || patient == null) return;
        attempt(() -> booking.bookNow(actor, new HoldRequest(slot, null, patient, null, v.minutes(), false), null, null, v.purpose()));
    }

    private void join(Actor actor, LocalDate today, Waiting w) {
        UUID doctor = jdbc.sql("SELECT id FROM doctor WHERE clinic_id = ? AND display_name = ?").params(actor.clinicId(), w.doctor())
                .query(UUID.class).optional().orElse(null);
        UUID patient = patient(actor, w.alias());
        if (doctor == null || patient == null) return;
        List<Window> windows = w.from() == null ? List.of()
                : IntStream.rangeClosed(1, 7).mapToObj(d -> new Window(d, w.from(), w.to())).toList();
        attempt(() -> waitlist.join(actor, new JoinRequest(doctor, today, today.plusDays(28), windows, null, null, null, patient, w.purpose())));
    }

    private UUID patient(Actor actor, String alias) {
        return jdbc.sql("SELECT id FROM patient WHERE clinic_id = ? AND alias = ?").params(actor.clinicId(), alias)
                .query(UUID.class).optional().orElse(null);
    }

    /** One transaction each: a time that cannot be booked leaves a gap in the sample day and nothing else. */
    private void attempt(Runnable step) {
        try {
            tx.executeWithoutResult(s -> step.run());
        } catch (ApiException e) {
            log.info("Demo day: skipped one entry ({})", e.getMessage());
        }
    }

    private Instant start(LocalDate day, Visit v) {
        return day.atTime(LocalTime.parse(v.at())).atZone(time.zone()).toInstant();
    }

    private static boolean weekend(LocalDate day) {
        return day.getDayOfWeek().getValue() >= DayOfWeek.SATURDAY.getValue();
    }
}
