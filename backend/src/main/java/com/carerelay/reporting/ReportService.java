package com.carerelay.reporting;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Clinic report (F39, spec 18). Every percentage carries its numerator and denominator; a zero denominator is
 * "unavailable", never 0 %. The population is one clinic-local date range, an optional doctor and a fixed
 * evaluation time (now).
 */
@Service
public class ReportService {
    private final JdbcClient jdbc;
    private final ClinicTime time;

    public ReportService(JdbcClient jdbc, ClinicTime time) {
        this.jdbc = jdbc;
        this.time = time;
    }

    /** A rate with its counts. {@code percent} is null when the denominator is zero ("unavailable"). */
    public record Ratio(long numerator, long denominator, Double percent) {
        static Ratio of(long num, long den) {
            return new Ratio(num, den, den == 0 ? null : Math.round(1000.0 * num / den) / 10.0);
        }
    }

    public record Outcomes(long completed, long missed, long unknown, long upcoming) {}

    public record ChannelRow(String channel, long offers, long accepted, long declined, long expired, long revoked) {}

    public record Report(LocalDate from, LocalDate to, UUID doctorId, OffsetDateTime evaluatedAt,
                         Ratio utilisation, long providerRemovedSlots, Ratio bookingRecovery, Ratio attendedRecovery,
                         Outcomes replacementOutcomes, Map<String, Long> filledByChannel, long earlierMoves,
                         long additionalVisits, Double medianDaysGained, List<ChannelRow> offersByChannel,
                         long callAttempts, long uncoveredCallTasks, Double minutesToRefill,
                         Double notificationsPerRecovered, long openCases, long openTasks, long reviewOverdue) {}

    @Transactional(readOnly = true)
    public Report clinic(Actor actor, LocalDate from, LocalDate to, UUID doctorId) {
        if (!actor.isAdmin()) throw ApiException.forbidden();
        LocalDate f = from == null ? time.today().minusDays(27) : from;
        LocalDate t = to == null ? time.today() : to;
        if (t.isBefore(f)) throw ApiException.invalid("to", "must be on or after from");
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("clinic", actor.clinicId());
        p.put("start", Timestamp.from(time.startOfDay(f)));
        p.put("end", Timestamp.from(time.startOfDay(t.plusDays(1))));
        p.put("now", Timestamp.from(time.now()));
        p.put("doctor", doctorId);
        String slots = """
                FROM slot s WHERE s.clinic_id = :clinic AND s.start_at >= :start AND s.start_at < :end
                  AND s.status <> 'RETIRED' AND (CAST(:doctor AS uuid) IS NULL OR s.doctor_id = :doctor)""";

        long serviceable = n("SELECT count(*) " + slots + " AND s.status <> 'BLOCKED' AND s.end_at <= :now", p);
        long completed = n("SELECT count(DISTINCT s.id) " + slots + " AND s.status <> 'BLOCKED' AND s.end_at <= :now "
                + "AND EXISTS (SELECT 1 FROM appointment a WHERE a.slot_id = s.id AND a.status = 'COMPLETED')", p);
        long removed = n("SELECT count(*) " + slots + " AND s.status = 'BLOCKED'", p);

        // recovery population: unique serviceable slots with a patient cancellation (several attempts = one slot)
        String cancelled = """
                SELECT s.id AS slot_id, min(v.opened_at) AS opened_at FROM vacancy v JOIN slot s ON s.id = v.slot_id
                WHERE v.cause = 'PATIENT_CANCEL' AND s.clinic_id = :clinic AND s.start_at >= :start AND s.start_at < :end
                  AND s.status NOT IN ('RETIRED','BLOCKED') AND (CAST(:doctor AS uuid) IS NULL OR s.doctor_id = :doctor)
                GROUP BY s.id""";
        String replacement = """
                SELECT c.slot_id, (SELECT a.status FROM appointment a WHERE a.slot_id = c.slot_id
                    AND a.created_at > c.opened_at
                    AND a.status IN ('BOOKED','CHECKED_IN','IN_PROGRESS','COMPLETED','NO_SHOW','LEFT_UNSEEN')
                    ORDER BY a.created_at DESC LIMIT 1) AS status,
                  (SELECT a.end_at FROM appointment a WHERE a.slot_id = c.slot_id AND a.created_at > c.opened_at
                    ORDER BY a.created_at DESC LIMIT 1) AS end_at
                FROM (""" + cancelled + ") c";
        record Rep(String status, java.time.Instant end) {}
        List<Rep> reps = jdbc.sql(replacement).params(p)
                .query((rs, i) -> new Rep(rs.getString(2), rs.getTimestamp(3) == null ? null : rs.getTimestamp(3).toInstant()))
                .list();
        long denominator = reps.size();
        long replaced = reps.stream().filter(r -> r.status() != null).count();
        long done = reps.stream().filter(r -> "COMPLETED".equals(r.status())).count();
        long missed = reps.stream().filter(r -> "NO_SHOW".equals(r.status()) || "LEFT_UNSEEN".equals(r.status())).count();
        long unknown = reps.stream().filter(r -> r.status() != null && List.of("BOOKED", "CHECKED_IN", "IN_PROGRESS")
                .contains(r.status()) && r.end() != null && !r.end().isAfter(time.now())).count();
        long upcoming = replaced - done - missed - unknown;

        Map<String, Long> byChannel = new LinkedHashMap<>();
        for (String c : List.of("WAITLIST", "PUBLIC", "STAFF")) byChannel.put(c, 0L);
        jdbc.sql("SELECT v.filled_channel, count(*) FROM vacancy v JOIN slot s ON s.id = v.slot_id WHERE v.status = 'FILLED' AND "
                        + "s.clinic_id = :clinic AND s.start_at >= :start AND s.start_at < :end AND "
                        + "(CAST(:doctor AS uuid) IS NULL OR s.doctor_id = :doctor) GROUP BY v.filled_channel").params(p)
                .query((rs, i) -> byChannel.put(rs.getString(1), rs.getLong(2))).list();
        long earlierMoves = n("""
                SELECT count(*) FROM vacancy v JOIN slot s ON s.id = v.slot_id JOIN appointment a ON a.id = v.filled_visit_id
                WHERE v.status = 'FILLED' AND a.prior_id IS NOT NULL AND s.clinic_id = :clinic AND s.start_at >= :start
                  AND s.start_at < :end AND (CAST(:doctor AS uuid) IS NULL OR s.doctor_id = :doctor)""", p);
        long filledTotal = byChannel.values().stream().mapToLong(Long::longValue).sum();
        Double median = jdbc.sql("""
                SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY
                  (CAST(o.start_at AT TIME ZONE 'Asia/Kolkata' AS date) - CAST(a.start_at AT TIME ZONE 'Asia/Kolkata' AS date)))
                FROM appointment a JOIN appointment o ON o.id = a.prior_id
                WHERE a.clinic_id = :clinic AND a.booking_channel = 'WAITLIST' AND a.start_at >= :start AND a.start_at < :end
                  AND (CAST(:doctor AS uuid) IS NULL OR a.doctor_id = :doctor)""").params(p).query(Double.class)
                .optional().orElse(null);

        List<ChannelRow> offers = jdbc.sql("""
                SELECT o.channel, count(*), count(*) FILTER (WHERE o.status = 'ACCEPTED'),
                  count(*) FILTER (WHERE o.status = 'DECLINED'), count(*) FILTER (WHERE o.status = 'EXPIRED'),
                  count(*) FILTER (WHERE o.status IN ('REVOKED','DELIVERY_FAILED'))
                FROM offer o JOIN vacancy v ON v.id = o.vacancy_id JOIN slot s ON s.id = v.slot_id
                WHERE s.clinic_id = :clinic AND s.start_at >= :start AND s.start_at < :end
                  AND (CAST(:doctor AS uuid) IS NULL OR s.doctor_id = :doctor) GROUP BY o.channel ORDER BY o.channel""")
                .params(p).query((rs, i) -> new ChannelRow(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4),
                        rs.getLong(5), rs.getLong(6))).list();
        long attempts = n("SELECT COALESCE(sum(attempts), 0) FROM call_task WHERE clinic_id = :clinic AND created_at >= :start AND created_at < :end", p);
        long uncovered = n("SELECT count(*) FROM call_task WHERE clinic_id = :clinic AND kind = 'OFFER_CALL' AND status = 'EXPIRED' "
                + "AND attempts = 0 AND created_at >= :start AND created_at < :end", p);
        Double refill = jdbc.sql("""
                SELECT avg(extract(epoch FROM (a.created_at - v.opened_at)) / 60.0) FROM vacancy v
                JOIN appointment a ON a.id = v.filled_visit_id JOIN slot s ON s.id = v.slot_id
                WHERE v.status = 'FILLED' AND s.clinic_id = :clinic AND s.start_at >= :start AND s.start_at < :end
                  AND (CAST(:doctor AS uuid) IS NULL OR s.doctor_id = :doctor)""").params(p).query(Double.class)
                .optional().map(x -> Math.round(x * 10) / 10.0).orElse(null);
        long notes = n("""
                SELECT count(*) FROM inbox_item i WHERE i.clinic_id = :clinic AND i.kind IN ('OFFER_CREATED','OFFER_CLOSED')
                  AND i.created_at >= :start AND i.created_at < :end""", p);
        long openCases = n("SELECT count(*) FROM disruption_case WHERE clinic_id = :clinic AND status = 'OPEN'", p);
        long openTasks = n("SELECT count(*) FROM call_task WHERE clinic_id = :clinic AND status = 'OPEN'", p);
        long overdue = n("SELECT count(*) FROM call_task WHERE clinic_id = :clinic AND kind = 'REVIEW_OVERDUE' AND created_at >= :start AND created_at < :end", p);

        return new Report(f, t, doctorId, time.serverNow(), Ratio.of(completed, serviceable), removed,
                Ratio.of(replaced, denominator), Ratio.of(done, denominator),
                new Outcomes(done, missed, unknown, upcoming), byChannel, earlierMoves, filledTotal - earlierMoves,
                median, offers, attempts, uncovered, refill,
                byChannel.get("WAITLIST") == 0 ? null : Math.round(10.0 * notes / byChannel.get("WAITLIST")) / 10.0,
                openCases, openTasks, overdue);
    }

    private long n(String sql, Map<String, Object> p) {
        return jdbc.sql(sql).params(p).query(Long.class).single();
    }
}
