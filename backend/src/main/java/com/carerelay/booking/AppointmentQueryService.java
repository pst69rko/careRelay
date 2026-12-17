package com.carerelay.booking;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Read side of visits (F04, F20). Week 1 only reads; holds, confirmation, move and cancel arrive in Week 2.
 * Ownership is part of every query, so another patient's visit is simply "not found" (404).
 */
@Service
public class AppointmentQueryService {
    private final JdbcClient jdbc;
    private final ClinicTime time;

    public AppointmentQueryService(JdbcClient jdbc, ClinicTime time) {
        this.jdbc = jdbc;
        this.time = time;
    }

    public record VisitView(UUID id, String referenceCode, String status, OffsetDateTime startAt,
                            OffsetDateTime endAt, UUID doctorId, String doctorName, String location, int version) {}

    private static final String SELECT = """
            SELECT a.id, a.reference_code, a.status, a.start_at, a.end_at, a.doctor_id, d.display_name, l.name,
              a.version
            FROM appointment a JOIN doctor d ON d.id = a.doctor_id JOIN slot s ON s.id = a.slot_id
            JOIN location l ON l.id = s.location_id
            """;

    public VisitView get(Actor actor, UUID id) {
        String scope = switch (actor.role()) {
            case PATIENT -> " AND a.patient_id = :owner";
            case DOCTOR -> " AND a.doctor_id = :owner";
            case ADMIN -> "";
        };
        var stmt = jdbc.sql(SELECT + " WHERE a.id = :id AND a.clinic_id = :clinic" + scope)
                .param("id", id).param("clinic", actor.clinicId());
        if (actor.isPatient()) stmt = stmt.param("owner", actor.patientId());
        if (actor.isDoctor()) stmt = stmt.param("owner", actor.doctorId());
        return stmt.query((rs, n) -> map(rs)).optional().orElseThrow(ApiException::notFound);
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

    private VisitView map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new VisitView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                time.local(rs.getTimestamp(4).toInstant()), time.local(rs.getTimestamp(5).toInstant()),
                rs.getObject(6, UUID.class), rs.getString(7), rs.getString(8), rs.getInt(9));
    }
}
