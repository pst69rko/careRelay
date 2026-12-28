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
    private final DemoHistory history;
    private final DemoDay day;

    public DemoSeeder(JdbcClient jdbc, PasswordEncoder encoder, CareRelayProperties props, TransactionTemplate tx,
                      SlotGenerationJob generation, DemoHistory history, DemoDay day) {
        this.day = day;
        this.history = history;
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
        // the demo clinic of earlier versions is the same place under a new name
        jdbc.sql("UPDATE clinic SET name = ? WHERE name = 'CareRelay Demo Clinic' AND is_demo").param(props.defaultClinicName()).update();
        boolean clinic = jdbc.sql("SELECT count(*) FROM clinic WHERE name = ?").param(props.defaultClinicName())
                .query(Long.class).single() > 0;
        // checked apart from the clinic, so a demo database of an earlier version is brought up to date
        boolean platform = jdbc.sql("SELECT count(*) FROM user_account WHERE email = ?").param(PLATFORM_ADMIN)
                .query(Long.class).single() > 0;
        boolean hospital = jdbc.sql("SELECT count(*) FROM clinic WHERE name = ? AND kind = 'MULTI_SPECIALTY'")
                .param(props.defaultClinicName()).query(Long.class).single() > 0;
        if (clinic && platform && hospital) {
            log.info("Demo data already present; seed skipped");
            return;
        }
        tx.executeWithoutResult(s -> {
            if (!clinic) seed(password);
            UUID main = id("SELECT id FROM clinic WHERE name = ? ORDER BY created_at LIMIT 1", props.defaultClinicName());
            if (!hospital) seedHospital(main, password);
            if (!platform) seedPlatform(main, password);
            if (!hospital) day.past(main);
        });
        generation.runAll();
        if (!hospital) day.ahead(id("SELECT id FROM clinic WHERE name = ? ORDER BY created_at LIMIT 1", props.defaultClinicName()));
        log.info("Demo seeded: platform admin '{}', hospital administrator 'reception', doctors 'rao', 'iyer', 'menon', 'bose' and 'thomas', "
                + "patients P001-P100", PLATFORM_ADMIN);
    }

    static final String PLATFORM_ADMIN = "platform@carerelay.example";

    /** Four specialties, five doctors, and patients with names and WhatsApp numbers. */
    private void seedHospital(UUID main, String password) {
        String hash = encoder.encode(password);
        jdbc.sql("UPDATE clinic SET kind = 'MULTI_SPECIALTY', registration_number = 'DEMO-0001', address_line = '12 Garden Road', "
                + "city = 'Pune', phone = '020 5550 0101' WHERE id = ?").param(main).update();
        jdbc.sql("UPDATE user_account SET full_name = 'Anita Desai' WHERE clinic_id = ? AND login = 'reception'").param(main).update();
        UUID general = id("SELECT id FROM specialty WHERE clinic_id = ? AND name = 'General Medicine'", main);
        UUID ortho = id("INSERT INTO specialty (clinic_id, name) VALUES (?, 'Orthopedics') RETURNING id", main);
        UUID children = id("INSERT INTO specialty (clinic_id, name) VALUES (?, 'Pediatrics') RETURNING id", main);
        UUID first = id("SELECT id FROM location WHERE clinic_id = ? ORDER BY created_at, name LIMIT 1", main);
        UUID second = id("INSERT INTO location (clinic_id, name, address_line) VALUES (?, 'Clinic B', ?) RETURNING id", main,
                "12 Garden Road, first floor (fictional)");
        doctor(main, "menon", "Dr Menon", general, first, hash);
        doctor(main, "bose", "Dr Bose", ortho, second, hash);
        doctor(main, "thomas", "Dr Thomas", children, second, hash);
        jdbc.sql("UPDATE doctor SET registration_number = 'MMC-' || (20140 + ascii(substr(display_name, 4, 1))) WHERE clinic_id = ?")
                .param(main).update();
        linkSpecialties();
        for (int i = 0; i < NAMES.length; i++) {
            // +91 55500... is not a mobile range, so these numbers belong to nobody
            jdbc.sql("""
                    UPDATE patient SET full_name = ?, whatsapp_number = ?, whatsapp_consent_at = now(),
                      whatsapp_consent_by = user_id, default_channel = 'WHATSAPP' WHERE clinic_id = ? AND alias = ?""")
                    .params(NAMES[i], "+9155500001%02d".formatted(i + 1), main, "P%03d".formatted(i + 1)).update();
        }
    }

    /** The clinic-first part: a platform administrator, more clinics to find, and open requests. */
    private void seedPlatform(UUID main, String password) {
        String hash = encoder.encode(password);
        id("INSERT INTO user_account (login, email, password_hash, role) VALUES (?, ?, ?, 'PLATFORM_ADMIN') RETURNING id",
                PLATFORM_ADMIN, PLATFORM_ADMIN, hash);
        history.seed(main);
        clinic(hash, "Sunrise Hospital", "HOSPITAL", "DEMO-0002", "14 River Lane", "Pune", "020 5550 0102", "sunrise",
                new String[][] {{"Dr Kulkarni", "Orthopedics"}, {"Dr Fernandes", "Cardiology"}, {"Dr Bose", "Pediatrics"}});
        clinic(hash, "Green Leaf Skin Clinic", "CLINIC", "DEMO-0003", "7 Garden Street", "Mumbai", "022 5550 0103",
                "greenleaf", new String[][] {{"Dr Mehta", "Dermatology"}});
        request("Hillside Hospital", "MULTI_SPECIALTY", "DEMO-0106", "5 Hill Road", "Pune", "Meena Kapoor", "meena@hillside.example",
                "+915550000206", new String[][] {{"Dr Anand", "MMC-31021", "General Medicine"}, {"Dr Pinto", "MMC-31044", "Orthopedics"},
                    {"Dr Saxena", "MMC-31077", "Orthopedics"}, {"Dr Varma", "MMC-31090", "Pediatrics"}});
        request("Lakeview Children's Clinic", "CLINIC", "DEMO-0104", "3 Lake Road", "Nashik", "Meera Joshi", "meera@lakeview.example",
                "+915550000204", new String[][] {{"Dr Joshi", "MMC-32010", "Pediatrics"}});
        request("City Bone and Joint Centre", "HOSPITAL", "DEMO-0105", "88 Station Road", "Nagpur", "Arjun Nair", "arjun@citybone.example",
                "+915550000205", new String[][] {{"Dr Nair", "MMC-33001", "Orthopedics"}, {"Dr Kapse", "MMC-33002", "Orthopedics"}});
    }

    private static final String[] NAMES = {"Asha Patil", "Rohan Deshmukh", "Farida Khan", "Vikram Shah", "Neha Kulkarni",
        "Joseph D'Souza", "Lakshmi Iyer", "Imran Sheikh", "Pooja Rane", "Suresh Menon", "Kavita Joshi", "Dev Malhotra",
        "Meera Nambiar", "Arun Pillai", "Sana Qureshi", "Harish Rao", "Leela Thomas", "Omkar Sawant", "Priya Bhatt", "Zubin Mistry",
        "Anjali Ghosh", "Kabir Singh", "Tara Wagle", "Naveen Reddy", "Shalini Gupta", "Yusuf Ansari", "Ritu Chawla", "Ganesh More",
        "Hema Shinde", "Peter Fernandes"};

    private void clinic(String hash, String name, String kind, String registration, String address, String city,
                        String phone, String domain, String[][] doctors) {
        UUID clinic = id("""
                INSERT INTO clinic (name, time_zone, is_demo, kind, registration_number, address_line, city, phone)
                VALUES (?, ?, true, ?, ?, ?, ?, ?) RETURNING id""", name, props.clinicZone().getId(), kind, registration,
                address, city, phone);
        UUID location = id("INSERT INTO location (clinic_id, name, address_line) VALUES (?, ?, ?) RETURNING id", clinic,
                name, address + ", " + city);
        user(clinic, "admin@" + domain + ".example", hash, "ADMIN");
        for (String[] d : doctors) {
            UUID specialty = id("INSERT INTO specialty (clinic_id, name) VALUES (?, ?) RETURNING id", clinic, d[1]);
            String login = d[0].substring(3).toLowerCase(java.util.Locale.ROOT) + "@" + domain + ".example";
            doctor(clinic, login, d[0], specialty, location, hash);
        }
        jdbc.sql("UPDATE user_account SET email = login WHERE clinic_id = ? AND email IS NULL").param(clinic).update();
        linkSpecialties();
    }

    private void linkSpecialties() {
        jdbc.sql("UPDATE specialty s SET catalogue_id = g.id FROM specialty_catalogue g "
                + "WHERE lower(g.name) = lower(s.name) AND s.catalogue_id IS NULL").update();
    }

    /** @param doctors name, registration number and specialty of each */
    private void request(String name, String kind, String registration, String address, String city, String admin, String email,
                         String whatsapp, String[][] doctors) {
        UUID request = id("""
                INSERT INTO clinic_request (kind, name, registration_number, address_line, city, phone, specialty_ids,
                  admin_name, admin_email, admin_whatsapp, link_hash, link_expires_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, '0253 5550 104', '{}', ?, ?, ?, encode(sha256(gen_random_uuid()::text::bytea), 'hex'),
                  now() + interval '30 days', now(), now()) RETURNING id""",
                kind, name, registration, address, city, admin, email, whatsapp);
        for (String[] d : doctors) {
            jdbc.sql("""
                    UPDATE clinic_request r SET specialty_ids = CASE WHEN g.id = ANY (specialty_ids) THEN specialty_ids ELSE specialty_ids || g.id END,
                      doctors = doctors || jsonb_build_object('name', CAST(? AS text), 'registrationNumber', CAST(? AS text), 'specialtyId', g.id)
                    FROM specialty_catalogue g WHERE g.name = ? AND r.id = ?""").params(d[0], d[1], d[2], request).update();
        }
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
