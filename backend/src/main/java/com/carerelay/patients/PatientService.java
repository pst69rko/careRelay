package com.carerelay.patients;

import com.carerelay.booking.AppointmentQueryService;
import com.carerelay.booking.AppointmentQueryService.VisitView;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.messaging.PhoneNumber;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.identity.AccountService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A clinic sees only its own patients: the same person at two clinics is two records that never meet. */
@Service
public class PatientService {
    private final JdbcClient jdbc;
    private final AccountService accounts;
    private final AppointmentQueryService visits;
    private final DecisionEventWriter audit;
    private final ClinicTime time;

    PatientService(JdbcClient jdbc, AccountService accounts, AppointmentQueryService visits, DecisionEventWriter audit,
                   ClinicTime time) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.visits = visits;
        this.audit = audit;
        this.time = time;
    }

    /**
     * @param alias    the name to show; kept under this key for the screens that already read it
     * @param messages ON, OFF (not agreed or no number) or STOPPED (the patient sent STOP)
     */
    public record PatientRow(UUID id, String alias, String whatsappNumber, String messages, int visits,
                             OffsetDateTime lastVisitAt, OffsetDateTime nextVisitAt) {}

    public record NewPatient(String fullName, String whatsappNumber, boolean consent) {}

    public record PatientRecord(PatientRow patient, List<VisitView> upcoming, List<VisitView> history) {}

    private static final String ROW = """
            SELECT p.id, p.display_name, p.whatsapp_number,
              CASE WHEN p.whatsapp_opt_out_at IS NOT NULL THEN 'STOPPED'
                   WHEN p.whatsapp_number IS NULL OR p.whatsapp_consent_at IS NULL THEN 'OFF' ELSE 'ON' END,
              (SELECT count(*) FROM appointment a WHERE a.patient_id = p.id AND a.status = 'COMPLETED'),
              (SELECT max(a.start_at) FROM appointment a WHERE a.patient_id = p.id AND a.status = 'COMPLETED'),
              (SELECT min(a.start_at) FROM appointment a WHERE a.patient_id = p.id AND a.status = 'BOOKED'
                 AND a.start_at > :now)
            FROM patient p WHERE p.clinic_id = :clinic """;

    /** By name, alias or any part of the number. */
    public List<PatientRow> find(Actor actor, String q) {
        String text = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        String digits = text.replaceAll("\\D", "");
        return jdbc.sql(ROW + """
                 AND (:text = '' OR position(:text IN lower(p.display_name)) > 0 OR position(:text IN lower(p.alias)) > 0
                   OR (length(:digits) >= 3 AND position(:digits IN p.whatsapp_number) > 0))
                ORDER BY p.display_name, p.id LIMIT 30""")
                .param("now", Timestamp.from(time.now())).param("clinic", actor.clinicId())
                .param("text", text).param("digits", digits).query((rs, n) -> row(rs)).list();
    }

    public PatientRow get(Actor actor, UUID id) {
        return jdbc.sql(ROW + " AND p.id = :id").param("now", Timestamp.from(time.now()))
                .param("clinic", actor.clinicId()).param("id", id).query((rs, n) -> row(rs)).optional()
                .orElseThrow(ApiException::notFound);
    }

    /** Opening a record is itself recorded: who looked at which patient, and when. */
    @Transactional
    public PatientRecord record(Actor actor, UUID id) {
        PatientRow p = get(actor, id);
        List<VisitView> upcoming = visits.list(actor, id, true);
        List<VisitView> history = visits.list(actor, id, false);
        if (actor.isDoctor()) {
            // a doctor sees their own patients and what they came to this doctor for
            upcoming = upcoming.stream().filter(v -> v.doctorId().equals(actor.doctorId())).toList();
            history = history.stream().filter(v -> v.doctorId().equals(actor.doctorId())).toList();
            if (upcoming.isEmpty() && history.isEmpty()) throw ApiException.notFound();
        }
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), id, "PATIENT", id,
                "PATIENT_RECORD_VIEWED", null, null, null, Map.of()));
        return new PatientRecord(p, upcoming, history);
    }

    /** The same name with the same number is the same person; a family sharing a number stays separate people. */
    @Transactional
    public PatientRow add(Actor actor, NewPatient in) {
        PhoneNumber number = PhoneNumber.parse("whatsappNumber", in.whatsappNumber());
        String name = in.fullName().trim().replaceAll("\\s+", " ");
        // two front desks adding the same new patient at once must not create two records
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")
                .param(actor.clinicId() + number.value() + name.toLowerCase(Locale.ROOT)).query((rs, n) -> 1).single();
        Optional<UUID> known = jdbc.sql("""
                SELECT id FROM patient WHERE clinic_id = ? AND whatsapp_number = ? AND lower(full_name) = lower(?)
                ORDER BY created_at LIMIT 1""").params(actor.clinicId(), number.value(), name).query(UUID.class).optional();
        if (known.isPresent()) {
            if (in.consent()) agree(actor, known.get());
            return get(actor, known.get());
        }
        return get(actor, accounts.addPatient(actor.clinicId(), null,
                new AccountService.Contact(name, number, in.consent(), actor.userId())).patientId());
    }

    @Transactional
    public PatientRow update(Actor actor, UUID id, NewPatient in) {
        PatientRow before = get(actor, id);
        PhoneNumber number = PhoneNumber.parse("whatsappNumber", in.whatsappNumber());
        boolean newNumber = !number.value().equals(before.whatsappNumber());
        // consent and STOP belong to a number, so a new number starts without either
        jdbc.sql("""
                UPDATE patient SET full_name = :name, whatsapp_number = :number,
                  whatsapp_consent_at = CASE WHEN :fresh THEN NULL ELSE whatsapp_consent_at END,
                  whatsapp_consent_by = CASE WHEN :fresh THEN NULL ELSE whatsapp_consent_by END,
                  whatsapp_opt_out_at = CASE WHEN :fresh THEN NULL ELSE whatsapp_opt_out_at END
                WHERE id = :id""").param("name", in.fullName().trim()).param("number", number.value())
                .param("fresh", newNumber || !in.consent()).param("id", id).update();
        if (in.consent()) agree(actor, id);
        else jdbc.sql("UPDATE patient SET default_channel = 'CALL' WHERE id = ? AND default_channel = 'WHATSAPP'")
                .param(id).update();
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), id, "PATIENT", id,
                "PATIENT_UPDATED", null, null, null, Map.of("numberChanged", newNumber, "consent", in.consent())));
        return get(actor, id);
    }

    private void agree(Actor actor, UUID id) {
        jdbc.sql("""
                UPDATE patient SET whatsapp_consent_at = ?, whatsapp_consent_by = ?, default_channel = 'WHATSAPP'
                WHERE id = ? AND whatsapp_consent_at IS NULL""")
                .params(Timestamp.from(time.now()), actor.userId(), id).update();
    }

    private PatientRow row(ResultSet rs) throws SQLException {
        return new PatientRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5),
                rs.getTimestamp(6) == null ? null : time.local(rs.getTimestamp(6).toInstant()),
                rs.getTimestamp(7) == null ? null : time.local(rs.getTimestamp(7).toInstant()));
    }
}
