package com.carerelay.support;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Builds isolated clinics (workspaces) with fictional accounts directly in the database. */
public class Fixtures {
    public static final String PASSWORD = "test-password-1";

    private final JdbcClient jdbc;
    private final String hash;

    public Fixtures(JdbcClient jdbc, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.hash = encoder.encode(PASSWORD);
    }

    public record Clinic(UUID id, UUID locationId, UUID specialtyId) {}

    public record Account(UUID userId, UUID profileId, String login) {}

    public Clinic clinic() {
        UUID clinic = id("INSERT INTO clinic (name) VALUES (?) RETURNING id", "Test clinic " + UUID.randomUUID());
        UUID loc = id("INSERT INTO location (clinic_id, name) VALUES (?, 'Clinic A') RETURNING id", clinic);
        UUID spec = id("INSERT INTO specialty (clinic_id, name) VALUES (?, 'General Medicine') RETURNING id", clinic);
        return new Clinic(clinic, loc, spec);
    }

    public Account admin(Clinic c, String login) {
        return new Account(user(c, login, "ADMIN"), null, login);
    }

    public Account patient(Clinic c, String alias) {
        UUID user = user(c, alias, "PATIENT");
        UUID p = id("INSERT INTO patient (clinic_id, user_id, alias) VALUES (?, ?, ?) RETURNING id", c.id(), user, alias);
        return new Account(user, p, alias);
    }

    public Account doctor(Clinic c, String login, String name) {
        UUID user = user(c, login, "DOCTOR");
        UUID d = id("""
                INSERT INTO doctor (clinic_id, user_id, specialty_id, default_location_id, display_name)
                VALUES (?, ?, ?, ?, ?) RETURNING id""", c.id(), user, c.specialtyId(), c.locationId(), name);
        return new Account(user, d, login);
    }

    public UUID slot(Clinic c, UUID doctorId, Instant start, Instant end, String status) {
        return id("""
                INSERT INTO slot (clinic_id, doctor_id, location_id, start_at, end_at, status)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id""",
                c.id(), doctorId, c.locationId(), Timestamp.from(start), Timestamp.from(end), status);
    }

    /** A BOOKED visit on an existing slot (Week 2 creates these through hold + confirm). */
    public UUID book(Clinic c, UUID slotId, Account patient) {
        jdbc.sql("UPDATE slot SET status = 'BOOKED' WHERE id = ?").param(slotId).update();
        return id("""
                INSERT INTO appointment (clinic_id, slot_id, patient_id, doctor_id, start_at, end_at, status,
                  reference_code, booked_by, booking_channel)
                SELECT s.clinic_id, s.id, ?, s.doctor_id, s.start_at, s.end_at, 'BOOKED', ?, ?, 'SELF'
                FROM slot s WHERE s.id = ? RETURNING id""",
                patient.profileId(), "CR-" + UUID.randomUUID().toString().substring(0, 7).toUpperCase(),
                patient.userId(), slotId);
    }

    /** A platform administrator; the login is a fresh email. */
    public String platformAdmin() {
        String email = "platform-" + UUID.randomUUID() + "@test.example";
        id("INSERT INTO user_account (login, email, password_hash, role) VALUES (?, ?, ?, 'PLATFORM_ADMIN') RETURNING id",
                email, email, hash);
        return email;
    }

    private UUID user(Clinic c, String login, String role) {
        return id("INSERT INTO user_account (clinic_id, login, password_hash, role) VALUES (?, ?, ?, ?) RETURNING id",
                c.id(), login, hash, role);
    }

    private UUID id(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(UUID.class).single();
    }
}
