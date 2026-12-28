package com.carerelay.availability;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * F12: search returns AVAILABLE slots starting after now + booking cutoff, sorted by start then id, with an
 * opaque (start, id) cursor. A result is a snapshot; holds always revalidate under lock (Week 2).
 */
@Service
public class SlotSearchService {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final CareRelayProperties props;

    public SlotSearchService(JdbcClient jdbc, ClinicTime time, CareRelayProperties props) {
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
    }

    public record SlotItem(UUID id, OffsetDateTime startAt, OffsetDateTime endAt, int durationMinutes, UUID doctorId,
                           String doctorName, String specialty, String location, int version) {}

    public record SearchResult(List<SlotItem> items, String nextCursor, OffsetDateTime serverNow) {}

    /**
     * Only starts from which {@code minutes} are free without a gap. Free times of one doctor never overlap, so it is
     * enough that the free times inside the wanted stretch add up to its full length.
     */
    private static final String FITS = """
             AND (SELECT sum(x.end_at - x.start_at) FROM slot x WHERE x.doctor_id = s.doctor_id
               AND x.location_id = s.location_id AND x.status = 'AVAILABLE' AND x.start_at >= s.start_at
               AND x.end_at <= s.start_at + make_interval(mins => :minutes)) = make_interval(mins => :minutes)
            """;

    private static void checkMinutes(Integer minutes) {
        if (minutes != null && (minutes < 15 || minutes > 240 || minutes % 15 != 0)) {
            throw ApiException.invalid("minutes", "must be a multiple of 15, up to 240");
        }
    }

    /** @param minutes the length of the visit: only times that fit are found. Null finds every published time as it is */
    public SearchResult search(Actor actor, UUID doctorId, UUID specialtyId, LocalDate date, Integer minutes,
                               String cursor) {
        checkMinutes(minutes);
        Instant now = time.now();
        StringBuilder sql = new StringBuilder("""
                SELECT s.id, s.start_at, s.end_at, s.version, d.id AS doctor_id, d.display_name, sp.name, l.name
                FROM slot s
                JOIN doctor d ON d.id = s.doctor_id
                LEFT JOIN specialty sp ON sp.id = d.specialty_id
                JOIN location l ON l.id = s.location_id
                WHERE s.clinic_id = :clinic AND s.status = 'AVAILABLE' AND d.active AND s.start_at > :minStart
                """);
        var q = new java.util.LinkedHashMap<String, Object>();
        q.put("clinic", actor.clinicId());
        q.put("minStart", Timestamp.from(now.plus(cutoffFor(actor))));
        if (doctorId != null) {
            sql.append(" AND d.id = :doctor");
            q.put("doctor", doctorId);
        }
        if (specialtyId != null) {
            sql.append(" AND d.specialty_id = :specialty");
            q.put("specialty", specialtyId);
        }
        if (date != null) {
            // the clinic-local day, e.g. 14 June IST = 13 June 18:30 UTC to 14 June 18:30 UTC
            sql.append(" AND s.start_at >= :dayStart AND s.start_at < :dayEnd");
            q.put("dayStart", Timestamp.from(time.startOfDay(date)));
            q.put("dayEnd", Timestamp.from(time.startOfDay(date.plusDays(1))));
        }
        if (cursor != null && !cursor.isBlank()) {
            Cursor c = Cursor.decode(cursor);
            sql.append(" AND (s.start_at, s.id) > (:cStart, :cId)");
            q.put("cStart", Timestamp.from(c.start()));
            q.put("cId", c.id());
        }
        if (minutes != null) {
            sql.append(FITS);
            q.put("minutes", minutes);
        }
        int size = props.searchPageSize();
        sql.append(" ORDER BY s.start_at, s.id LIMIT ").append(size + 1);
        List<SlotItem> rows = jdbc.sql(sql.toString()).params(q)
                .query((rs, n) -> {
                    Instant s = rs.getTimestamp(2).toInstant();
                    Instant e = minutes == null ? rs.getTimestamp(3).toInstant()
                            : s.plus(java.time.Duration.ofMinutes(minutes));
                    return new SlotItem(rs.getObject(1, UUID.class), time.local(s), time.local(e),
                            (int) java.time.Duration.between(s, e).toMinutes(), rs.getObject(5, UUID.class),
                            rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(4));
                }).list();
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            SlotItem last = rows.get(size - 1);
            next = new Cursor(last.startAt().toInstant(), last.id()).encode();
        }
        return new SearchResult(rows, next, time.serverNow());
    }

    /** Same rule as BookingService: staff may use a time until it starts, patients only up to the cutoff. */
    private java.time.Duration cutoffFor(Actor actor) {
        return actor.isAdmin() ? java.time.Duration.ZERO : props.bookingCutoff();
    }

    public record DayCount(LocalDate date, int free) {}

    /**
     * How many bookable times each clinic-local day has, for the calendar on the search page. Days with none are left
     * out. Same rules as {@link #search}, and like it only a snapshot.
     */
    public List<DayCount> days(Actor actor, UUID doctorId, UUID specialtyId, Integer minutes) {
        checkMinutes(minutes);
        StringBuilder sql = new StringBuilder("""
                SELECT (s.start_at AT TIME ZONE :zone)::date AS day, count(*)
                FROM slot s JOIN doctor d ON d.id = s.doctor_id
                WHERE s.clinic_id = :clinic AND s.status = 'AVAILABLE' AND d.active AND s.start_at > :minStart
                """);
        var q = new java.util.LinkedHashMap<String, Object>();
        q.put("zone", time.zone().getId());
        q.put("clinic", actor.clinicId());
        q.put("minStart", Timestamp.from(time.now().plus(cutoffFor(actor))));
        if (doctorId != null) {
            sql.append(" AND d.id = :doctor");
            q.put("doctor", doctorId);
        }
        if (specialtyId != null) {
            sql.append(" AND d.specialty_id = :specialty");
            q.put("specialty", specialtyId);
        }
        if (minutes != null) {
            sql.append(FITS);
            q.put("minutes", minutes);
        }
        sql.append(" GROUP BY day ORDER BY day");
        return jdbc.sql(sql.toString()).params(q)
                .query((rs, n) -> new DayCount(rs.getObject(1, LocalDate.class), rs.getInt(2))).list();
    }

    public record NextFree(UUID doctorId, OffsetDateTime startAt) {}

    /** The first bookable time of every doctor who has one, for the list of doctors. */
    public List<NextFree> nextFree(Actor actor) {
        return jdbc.sql("""
                SELECT s.doctor_id, min(s.start_at) FROM slot s JOIN doctor d ON d.id = s.doctor_id
                WHERE s.clinic_id = ? AND s.status = 'AVAILABLE' AND d.active AND s.start_at > ? GROUP BY s.doctor_id""")
                .params(actor.clinicId(), Timestamp.from(time.now().plus(cutoffFor(actor))))
                .query((rs, n) -> new NextFree(rs.getObject(1, UUID.class), time.local(rs.getTimestamp(2).toInstant())))
                .list();
    }

    record Cursor(Instant start, UUID id) {
        String encode() {
            String raw = start.toEpochMilli() + "|" + id;
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
        }

        static Cursor decode(String s) {
            try {
                String[] p = new String(Base64.getUrlDecoder().decode(s), StandardCharsets.UTF_8).split("\\|");
                return new Cursor(Instant.ofEpochMilli(Long.parseLong(p[0])), UUID.fromString(p[1]));
            } catch (RuntimeException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "The cursor is not valid.");
            }
        }
    }
}
