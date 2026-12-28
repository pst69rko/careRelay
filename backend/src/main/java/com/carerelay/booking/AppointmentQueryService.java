package com.carerelay.booking;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Read side of visits (F04, F20, F41). Ownership is part of every query, so another patient's visit is simply
 * "not found" (404). The timeline is the audit trail of the visit: patients see a safe version (what happened and
 * when), staff also see who did it and why.
 */
@Service
public class AppointmentQueryService {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final JsonMapper json;

    public AppointmentQueryService(JdbcClient jdbc, ClinicTime time, JsonMapper json) {
        this.jdbc = jdbc;
        this.time = time;
        this.json = json;
    }

    public record VisitView(UUID id, String referenceCode, String status, OffsetDateTime startAt,
                            OffsetDateTime endAt, int durationMinutes, UUID doctorId, String doctorName,
                            String specialty, String location, UUID patientId, String patientAlias,
                            String bookingChannel, UUID priorId, UUID earlierEntryId, boolean openCase,
                            int version, String purpose, String messageStatus, String outcomeCode) {}

    public record TimelineItem(OffsetDateTime at, String event, String fromStatus, String toStatus,
                               String reasonCode, String actor, Map<String, Object> details) {}

    public record VisitDetail(VisitView visit, List<TimelineItem> timeline, OffsetDateTime serverNow) {}

    private static final String SELECT = """
            SELECT a.id, a.reference_code, a.status, a.start_at, a.end_at, a.doctor_id, d.display_name, sp.name,
              l.name, a.patient_id, p.display_name, a.booking_channel, a.prior_id,
              (SELECT w.id FROM wait_entry w WHERE w.original_visit_id = a.id AND w.status = 'ACTIVE'),
              EXISTS (SELECT 1 FROM disruption_case c WHERE c.source_visit_id = a.id AND c.status = 'OPEN'),
              a.version, a.purpose,
              (SELECT m.status FROM whatsapp_message m WHERE m.visit_id = a.id AND m.template IS NOT NULL
                ORDER BY m.created_at DESC, m.id LIMIT 1), a.outcome_code
            FROM appointment a JOIN doctor d ON d.id = a.doctor_id
            LEFT JOIN specialty sp ON sp.id = d.specialty_id
            JOIN slot s ON s.id = a.slot_id JOIN location l ON l.id = s.location_id JOIN patient p ON p.id = a.patient_id
            """;

    public VisitView get(Actor actor, UUID id) {
        String scope = switch (actor.role()) {
            case PATIENT -> " AND a.patient_id = :owner";
            case DOCTOR -> " AND a.doctor_id = :owner";
            case ADMIN -> "";
            case PLATFORM_ADMIN -> throw ApiException.forbidden(); // never sees patient records
        };
        var stmt = jdbc.sql(SELECT + " WHERE a.id = :id AND a.clinic_id = :clinic" + scope)
                .param("id", id).param("clinic", actor.clinicId());
        if (actor.isPatient()) stmt = stmt.param("owner", actor.patientId());
        if (actor.isDoctor()) stmt = stmt.param("owner", actor.doctorId());
        return stmt.query((rs, n) -> map(rs)).optional().orElseThrow(ApiException::notFound);
    }

    public VisitDetail detail(Actor actor, UUID id) {
        VisitView v = get(actor, id);
        boolean staff = !actor.isPatient();
        // the visit's own events plus the events of reservations that created it or were bound to it
        List<TimelineItem> timeline = jdbc.sql("""
                SELECT e.occurred_at, e.event, e.from_status, e.to_status, e.reason_code, u.login, e.details::text
                FROM decision_event e LEFT JOIN user_account u ON u.id = e.actor_id
                WHERE e.clinic_id = ? AND e.entity_type = 'APPOINTMENT' AND e.entity_id = ?
                ORDER BY e.occurred_at, e.id""")
                .params(actor.clinicId(), id)
                .query((rs, n) -> new TimelineItem(time.local(rs.getTimestamp(1).toInstant()), rs.getString(2),
                        rs.getString(3), rs.getString(4), staff ? rs.getString(5) : null,
                        staff ? (rs.getString(6) == null ? "system" : rs.getString(6)) : null,
                        staff ? readMap(rs.getString(7)) : null))
                .list();
        return new VisitDetail(v, timeline, time.serverNow());
    }

    /** Upcoming = active visits that have not ended; history = everything else (terminal visits stay visible). */
    public List<VisitView> list(Actor actor, UUID patientId, boolean upcoming) {
        UUID owner = actor.isPatient() ? actor.patientId() : patientId;
        if (owner == null) return List.of();
        String filter = upcoming
                ? " AND a.status IN ('BOOKED','CHECKED_IN','IN_PROGRESS','DISRUPTED') AND a.end_at > :now ORDER BY a.start_at"
                : " AND NOT (a.status IN ('BOOKED','CHECKED_IN','IN_PROGRESS','DISRUPTED') AND a.end_at > :now) ORDER BY a.start_at DESC";
        return jdbc.sql(SELECT + " WHERE a.clinic_id = :clinic AND a.patient_id = :owner" + filter)
                .param("clinic", actor.clinicId()).param("owner", owner).param("now", Timestamp.from(time.now()))
                .query((rs, n) -> map(rs)).list();
    }

    private VisitView map(ResultSet rs) throws SQLException {
        var start = rs.getTimestamp(4).toInstant();
        var end = rs.getTimestamp(5).toInstant();
        return new VisitView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), time.local(start),
                time.local(end), (int) java.time.Duration.between(start, end).toMinutes(),
                rs.getObject(6, UUID.class), rs.getString(7), rs.getString(8), rs.getString(9),
                rs.getObject(10, UUID.class), rs.getString(11), rs.getString(12), rs.getObject(13, UUID.class),
                rs.getObject(14, UUID.class), rs.getBoolean(15), rs.getInt(16), rs.getString(17), rs.getString(18),
                rs.getString(19));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMap(String text) {
        return text == null ? Map.of() : json.readValue(text, Map.class);
    }
}
