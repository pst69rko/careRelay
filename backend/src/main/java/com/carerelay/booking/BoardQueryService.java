package com.carerelay.booking;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Read model for the doctor's "Today" roster and the reception board (F24). One query per doctor and day joins
 * slot, current visit, live reservation, pending offer and open vacancy (CQRS-style: the write side keeps
 * normalised rows, this side shapes them for a screen).
 */
@Service
public class BoardQueryService {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final CareRelayProperties props;

    public BoardQueryService(JdbcClient jdbc, ClinicTime time, CareRelayProperties props) {
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
    }

    public record VisitCell(UUID id, String patientAlias, UUID patientId, String status, int version,
                            String referenceCode, String bookingChannel, String purpose, String outcomeCode) {}

    public record ReservationCell(UUID id, String kind, String patientAlias, OffsetDateTime expiresAt, UUID offerId,
                                  String channel) {}

    public record VacancyCell(UUID id, String status, String cause, OffsetDateTime reviewDueAt) {}

    /** {@code visit} is the visit that has this time, or else the last one that was cancelled in it. */
    public record BoardItem(UUID slotId, OffsetDateTime startAt, OffsetDateTime endAt, String slotStatus,
                            VisitCell visit, ReservationCell reservation, VacancyCell vacancy, List<String> flags) {}

    public record DoctorDay(UUID doctorId, String doctorName, String specialty, List<BoardItem> items) {}

    public record Board(LocalDate date, List<DoctorDay> doctors, int openTasks, int openCases, int reviewVacancies,
                        int activeHolds, OffsetDateTime serverNow) {}

    public record RosterItem(UUID appointmentId, OffsetDateTime startAt, OffsetDateTime endAt, String patientAlias,
                             String status, int version, List<String> flags, UUID patientId, String purpose) {}

    public record Roster(UUID doctorId, String doctorName, LocalDate date, List<RosterItem> items,
                         OffsetDateTime serverNow) {}

    public Board board(Actor actor, LocalDate date, UUID doctorId) {
        if (!actor.isAdmin()) throw ApiException.forbidden();
        LocalDate day = date == null ? time.today() : date;
        List<DoctorDay> days = new ArrayList<>();
        var doctors = jdbc.sql("SELECT d.id, d.display_name, s.name FROM doctor d LEFT JOIN specialty s ON s.id = d.specialty_id "
                        + "WHERE d.clinic_id = ? AND d.active" + (doctorId != null ? " AND d.id = ?" : "")
                        + " ORDER BY s.name NULLS FIRST, d.display_name")
                .params(doctorId != null ? new Object[] {actor.clinicId(), doctorId} : new Object[] {actor.clinicId()})
                .query((rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)}).list();
        for (Object[] d : doctors) {
            days.add(new DoctorDay((UUID) d[0], (String) d[1], (String) d[2], items(actor.clinicId(), (UUID) d[0], day)));
        }
        Instant now = time.now();
        int tasks = count("SELECT count(*) FROM call_task WHERE clinic_id = ? AND status = 'OPEN'", actor.clinicId());
        int cases = count("SELECT count(*) FROM disruption_case WHERE clinic_id = ? AND status = 'OPEN'",
                actor.clinicId());
        int review = count("SELECT count(*) FROM vacancy WHERE clinic_id = ? AND status = 'REVIEW'", actor.clinicId());
        int holds = jdbc.sql("SELECT count(*) FROM reservation WHERE clinic_id = ? AND state = 'ACTIVE' AND kind = 'HOLD' "
                        + "AND expires_at > ?").params(actor.clinicId(), Timestamp.from(now)).query(Integer.class)
                .single();
        return new Board(day, days, tasks, cases, review, holds, time.serverNow());
    }

    public Roster roster(Actor actor, UUID doctorId, LocalDate date) {
        UUID doctor = doctorId != null ? doctorId : actor.doctorId();
        if (actor.isPatient()) throw ApiException.forbidden();
        if (doctor == null) throw ApiException.invalid("doctorId", "choose a doctor");
        if (actor.isDoctor() && !doctor.equals(actor.doctorId())) throw ApiException.forbidden();
        String name = jdbc.sql("SELECT display_name FROM doctor WHERE id = ? AND clinic_id = ?")
                .params(doctor, actor.clinicId()).query(String.class).optional().orElseThrow(ApiException::notFound);
        LocalDate day = date == null ? time.today() : date;
        Instant now = time.now();
        List<RosterItem> items = new ArrayList<>();
        boolean nextMarked = false;
        for (BoardItem b : items(actor.clinicId(), doctor, day)) {
            if (b.visit() == null) continue;
            List<String> flags = new ArrayList<>(b.flags());
            String s = b.visit().status();
            if (VisitState.valueOf(s).wasCancelled()) continue; // a doctor sees who is coming, not who is not
            if (!nextMarked && ("BOOKED".equals(s) || "CHECKED_IN".equals(s)) && b.endAt().toInstant().isAfter(now)) {
                flags.add("NEXT");
                nextMarked = true;
            }
            items.add(new RosterItem(b.visit().id(), b.startAt(), b.endAt(), b.visit().patientAlias(), s,
                    b.visit().version(), flags, b.visit().patientId(), b.visit().purpose()));
        }
        return new Roster(doctor, name, day, items, time.serverNow());
    }

    private List<BoardItem> items(UUID clinicId, UUID doctorId, LocalDate day) {
        Instant now = time.now();
        Instant overdueBefore = now.minus(props.overdueVisitAfterEnd());
        return jdbc.sql("""
                SELECT s.id, s.start_at, s.end_at, s.status,
                  a.id, p.display_name, a.patient_id, a.status, a.version, a.reference_code, a.booking_channel,
                  r.id, r.kind, rp.display_name, r.expires_at, o.id, o.channel,
                  v.id, v.status, v.cause, v.review_due_at, a.purpose, a.outcome_code
                FROM slot s
                LEFT JOIN LATERAL (
                  SELECT * FROM appointment x WHERE x.slot_id = s.id AND x.status <> 'MOVED'
                  ORDER BY (x.status IN ('BOOKED','CHECKED_IN','IN_PROGRESS','COMPLETED')) DESC, x.created_at DESC LIMIT 1) a ON true
                LEFT JOIN patient p ON p.id = a.patient_id
                LEFT JOIN reservation r ON r.slot_id = s.id AND r.state = 'ACTIVE'
                LEFT JOIN patient rp ON rp.id = r.patient_id
                LEFT JOIN offer o ON o.reservation_id = r.id
                LEFT JOIN LATERAL (
                  SELECT * FROM vacancy y WHERE y.slot_id = s.id ORDER BY y.opened_at DESC LIMIT 1) v ON true
                WHERE s.clinic_id = ? AND s.doctor_id = ? AND s.status <> 'RETIRED'
                  AND s.start_at >= ? AND s.start_at < ?
                ORDER BY s.start_at""")
                .params(clinicId, doctorId, Timestamp.from(time.startOfDay(day)),
                        Timestamp.from(time.startOfDay(day.plusDays(1))))
                .query((rs, n) -> item(rs, now, overdueBefore)).list();
    }

    private BoardItem item(ResultSet rs, Instant now, Instant overdueBefore) throws SQLException {
        Instant start = rs.getTimestamp(2).toInstant();
        Instant end = rs.getTimestamp(3).toInstant();
        VisitCell visit = rs.getObject(5) == null ? null : new VisitCell(rs.getObject(5, UUID.class),
                rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8), rs.getInt(9), rs.getString(10),
                rs.getString(11), rs.getString(22), rs.getString(23));
        ReservationCell resv = rs.getObject(12) == null ? null : new ReservationCell(rs.getObject(12, UUID.class),
                rs.getString(13), rs.getString(14), time.local(rs.getTimestamp(15).toInstant()),
                rs.getObject(16, UUID.class), rs.getString(17));
        VacancyCell vac = rs.getObject(18) == null ? null : new VacancyCell(rs.getObject(18, UUID.class),
                rs.getString(19), rs.getString(20),
                rs.getTimestamp(21) == null ? null : time.local(rs.getTimestamp(21).toInstant()));
        List<String> flags = new ArrayList<>();
        if (visit != null) {
            String s = visit.status();
            if (("CHECKED_IN".equals(s) || "IN_PROGRESS".equals(s)) && !end.isAfter(overdueBefore)) flags.add("OVERDUE");
            if ("BOOKED".equals(s) && !now.isBefore(end)) flags.add("OUTCOME_UNKNOWN");
            if ("BOOKED".equals(s) && !now.isBefore(start.minus(props.checkinEarly())) && now.isBefore(end)) {
                flags.add("CHECKIN_OPEN");
            }
        }
        return new BoardItem(rs.getObject(1, UUID.class), time.local(start), time.local(end), rs.getString(4), visit,
                resv, vac, flags);
    }

    private int count(String sql, UUID clinicId) {
        return jdbc.sql(sql).param(clinicId).query(Integer.class).single();
    }
}
