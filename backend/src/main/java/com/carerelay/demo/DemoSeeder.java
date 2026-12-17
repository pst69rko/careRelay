package com.carerelay.demo;

import com.carerelay.availability.SlotGenerationJob;
import com.carerelay.common.CareRelayProperties;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Demo seed (spec section 23.2), "demo" profile only. Creates the clinic once; running again changes nothing.
 * Every demo account uses the password from CARERELAY_DEMO_PASSWORD, which is never committed.
 */
@Component
@Profile("demo")
public class DemoSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoSeeder.class);

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final CareRelayProperties props;
    private final TransactionTemplate tx;
    private final SlotGenerationJob generation;

    public DemoSeeder(JdbcClient jdbc, PasswordEncoder encoder, CareRelayProperties props, TransactionTemplate tx,
                      SlotGenerationJob generation) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.props = props;
        this.tx = tx;
        this.generation = generation;
    }

    @Override
    public void run(ApplicationArguments args) {
        String password = props.demo().password();
        if (password == null || password.length() < 8) {
            throw new IllegalStateException(
                    "Set CARERELAY_DEMO_PASSWORD (8+ characters) before starting with the demo profile.");
        }
        boolean exists = jdbc.sql("SELECT count(*) FROM clinic WHERE name = ?").param(props.defaultClinicName())
                .query(Long.class).single() > 0;
        if (exists) {
            log.info("Demo clinic already present; seed skipped");
            return;
        }
        tx.executeWithoutResult(s -> seed(password));
        generation.runAll();
        log.info("Demo clinic seeded: admin 'reception', doctors 'rao' and 'iyer', patients P001-P100");
    }

    private void seed(String password) {
        String hash = encoder.encode(password); // one hash shared by all demo accounts keeps start-up fast
        UUID clinic = id("INSERT INTO clinic (name, time_zone, is_demo) VALUES (?, ?, true) RETURNING id",
                props.defaultClinicName(), props.clinicZone().getId());
        UUID location = id("INSERT INTO location (clinic_id, name, address_line) VALUES (?, 'Clinic A', ?) RETURNING id",
                clinic, "1 Demo Road (fictional)");
        UUID general = id("INSERT INTO specialty (clinic_id, name) VALUES (?, 'General Medicine') RETURNING id", clinic);
        UUID derm = id("INSERT INTO specialty (clinic_id, name) VALUES (?, 'Dermatology') RETURNING id", clinic);
        user(clinic, "reception", hash, "ADMIN");
        doctor(clinic, "rao", "Dr Rao", general, location, hash);
        doctor(clinic, "iyer", "Dr Iyer", derm, location, hash);
        for (int i = 1; i <= 100; i++) {
            String alias = String.format("P%03d", i);
            UUID user = user(clinic, alias, hash, "PATIENT");
            jdbc.sql("INSERT INTO patient (clinic_id, user_id, alias) VALUES (?, ?, ?)").params(clinic, user, alias)
                    .update();
        }
    }

    /** Mon-Fri 09:00-12:00 with a 10:00-10:30 break, and 14:00-17:00, 30-minute visits. */
    private void doctor(UUID clinic, String login, String name, UUID specialty, UUID location, String hash) {
        UUID user = user(clinic, login, hash, "DOCTOR");
        UUID doctor = id("""
                INSERT INTO doctor (clinic_id, user_id, specialty_id, default_location_id, display_name, schedule_version)
                VALUES (?, ?, ?, ?, ?, 1) RETURNING id""", clinic, user, specialty, location, name);
        LocalDate from = LocalDate.of(2026, 1, 1);
        for (int weekday = 1; weekday <= 5; weekday++) {
            UUID morning = id("""
                    INSERT INTO schedule_rule (clinic_id, doctor_id, weekday, local_start, local_end, effective_from,
                      duration_minutes, revision) VALUES (?, ?, ?, ?, ?, ?, 30, 1) RETURNING id""",
                    clinic, doctor, weekday, LocalTime.of(9, 0), LocalTime.of(12, 0), from);
            jdbc.sql("INSERT INTO rule_break (rule_id, local_start, local_end) VALUES (?, ?, ?)")
                    .params(morning, LocalTime.of(10, 0), LocalTime.of(10, 30)).update();
            id("""
                    INSERT INTO schedule_rule (clinic_id, doctor_id, weekday, local_start, local_end, effective_from,
                      duration_minutes, revision) VALUES (?, ?, ?, ?, ?, ?, 30, 1) RETURNING id""",
                    clinic, doctor, weekday, LocalTime.of(14, 0), LocalTime.of(17, 0), from);
        }
    }

    private UUID user(UUID clinic, String login, String hash, String role) {
        return id("INSERT INTO user_account (clinic_id, login, password_hash, role) VALUES (?, ?, ?, ?) RETURNING id",
                clinic, login, hash, role);
    }

    private UUID id(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(UUID.class).single();
    }
}
