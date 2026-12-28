package com.carerelay.demo;

import com.carerelay.common.security.Actor;
import com.carerelay.common.security.Role;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.documents.ReportFileService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Past visits with purposes, bills and reports, so a patient's history has something to show in the demo. */
@Component
@ConditionalOnProperty(prefix = "carerelay.demo", name = "enabled", havingValue = "true")
class DemoHistory {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final ReportFileService reports;

    DemoHistory(JdbcClient jdbc, ClinicTime time, ReportFileService reports) {
        this.reports = reports;
        this.jdbc = jdbc;
        this.time = time;
    }

    /** @param paid null when the visit has no bill
     *  @param reports the names of the papers added to the visit */
    private record Past(String alias, String doctor, int daysAgo, int hour, String purpose, String charge, String paid, String... reports) {}

    private static final List<Past> PAST = List.of(
            new Past("P001", "Dr Rao", 180, 9, "Fever for three days", "500.00", "500.00"),
            new Past("P001", "Dr Rao", 95, 11, "Blood pressure check", "500.00", "500.00", "Blood test", "ECG"),
            new Past("P001", "Dr Iyer", 40, 15, "Skin rash on the arm", "700.00", "300.00", "Skin allergy test"),
            new Past("P002", "Dr Rao", 60, 9, "Back pain", "500.00", "500.00", "X-ray, lower back"),
            new Past("P002", "Dr Rao", 21, 14, "Back pain, follow-up", "400.00", "0"),
            new Past("P003", "Dr Iyer", 33, 11, "Acne treatment", "700.00", "700.00"),
            new Past("P004", "Dr Rao", 12, 16, "Annual check-up", "900.00", null, "Blood test"),
            new Past("P009", "Dr Bose", 28, 11, "Knee pain", "800.00", "800.00", "X-ray, left knee"),
            new Past("P011", "Dr Thomas", 90, 9, "Vaccination", "600.00", "600.00", "Vaccination record"));

    void seed(UUID clinic) {
        UUID admin = jdbc.sql("SELECT id FROM user_account WHERE clinic_id = ? AND role = 'ADMIN' ORDER BY created_at LIMIT 1")
                .param(clinic).query(UUID.class).optional().orElse(null);
        if (admin == null) return;
        int n = 0;
        for (Past p : PAST) {
            LocalDate day = time.today().minusDays(p.daysAgo());
            while (day.getDayOfWeek().getValue() >= DayOfWeek.SATURDAY.getValue()) day = day.minusDays(1);
            Instant start = day.atTime(p.hour(), 0).atZone(time.zone()).toInstant();
            Timestamp from = Timestamp.from(start);
            Timestamp to = Timestamp.from(start.plusSeconds(1800));
            UUID visit = jdbc.sql("""
                    WITH who AS (SELECT p.id AS patient, d.id AS doctor, d.default_location_id AS place
                        FROM patient p JOIN doctor d ON d.clinic_id = p.clinic_id
                        WHERE p.clinic_id = :c AND p.alias = :alias AND d.display_name = :doctor),
                      s AS (INSERT INTO slot (clinic_id, doctor_id, location_id, start_at, end_at, status)
                        SELECT :c, doctor, place, :from, :to, 'BOOKED' FROM who ON CONFLICT DO NOTHING RETURNING id)
                    INSERT INTO appointment (clinic_id, slot_id, patient_id, doctor_id, start_at, end_at, status,
                      reference_code, booked_by, booking_channel, purpose, checked_in_at, started_at, ended_at)
                    SELECT :c, s.id, who.patient, who.doctor, :from, :to, 'COMPLETED', :ref, :admin, 'STAFF', :purpose,
                      :from, :from, :to FROM who, s RETURNING id""")
                    .param("c", clinic).param("alias", p.alias()).param("doctor", p.doctor()).param("from", from)
                    .param("to", to).param("ref", "CR-DEMO-%02d".formatted(++n)).param("admin", admin)
                    .param("purpose", p.purpose()).query(UUID.class).optional().orElse(null);
            if (visit == null) continue;
            if (p.paid() != null) bill(clinic, visit, admin, to, p);
            for (String name : p.reports()) {
                reports.add(new Actor(admin, clinic, Role.ADMIN, "demo", null, null), visit, name, SamplePdf.of(name,
                        List.of("Sample report from the CareRelay demo. The patient and the values are not real.", "",
                                "Visit: " + p.purpose() + ", " + p.doctor(), "Date: " + day, "", "Result: within the normal range.")));
            }
        }
    }

    private void bill(UUID clinic, UUID visit, UUID admin, Timestamp at, Past p) {
        UUID bill = jdbc.sql("""
                WITH next AS (UPDATE clinic SET last_bill_number = last_bill_number + 1 WHERE id = :c RETURNING last_bill_number)
                INSERT INTO bill (clinic_id, patient_id, visit_id, number, total, created_by, created_at)
                SELECT :c, a.patient_id, a.id, last_bill_number, :total, :admin, :at FROM appointment a, next WHERE a.id = :visit
                RETURNING id""").param("c", clinic).param("total", new BigDecimal(p.charge())).param("admin", admin)
                .param("at", at).param("visit", visit).query(UUID.class).single();
        jdbc.sql("INSERT INTO bill_item (clinic_id, bill_id, position, description, quantity, unit_price) "
                + "VALUES (?, ?, 1, 'Consultation', 1, ?)").params(clinic, bill, new BigDecimal(p.charge())).update();
        BigDecimal paid = new BigDecimal(p.paid());
        if (paid.signum() > 0) {
            jdbc.sql("INSERT INTO bill_payment (clinic_id, bill_id, amount, method, received_by, received_at) "
                    + "VALUES (?, ?, ?, 'UPI', ?, ?)").params(clinic, bill, paid, admin, at).update();
        }
    }
}
