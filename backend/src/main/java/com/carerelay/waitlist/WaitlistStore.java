package com.carerelay.waitlist;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.engine.Model.Channel;
import com.carerelay.waitlist.engine.Model.EntryStatus;
import com.carerelay.waitlist.engine.Model.EntryType;
import com.carerelay.waitlist.engine.Model.LocalWindow;
import com.carerelay.waitlist.engine.Model.OfferHistory;
import com.carerelay.waitlist.engine.Model.OriginalVisit;
import com.carerelay.waitlist.engine.Model.PatientState;
import com.carerelay.waitlist.engine.Model.Vacancy;
import com.carerelay.waitlist.engine.Model.VisitInterval;
import com.carerelay.waitlist.engine.Model.WaitEntry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Builds the engine's input snapshots from the database (the "outbound adapter" of the hexagon around the pure
 * engine) and holds the small row types of the waitlist module.
 */
@Component
class WaitlistStore {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final CareRelayProperties props;

    WaitlistStore(JdbcClient jdbc, ClinicTime time, CareRelayProperties props) {
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
    }

    record VacancyRow(UUID id, UUID clinicId, UUID slotId, UUID doctorId, Instant start, Instant end, String status,
                      String cause, UUID sourceVisitId, Instant reviewDueAt) {
        Vacancy snapshot() {
            return new Vacancy(id, slotId, doctorId, start, end);
        }
    }

    record OfferRow(UUID id, UUID clinicId, UUID vacancyId, UUID entryId, UUID patientId, UUID reservationId,
                    String channel, Instant offeredAt, Instant expiresAt, String status, int version) {}

    static final String VACANCY = """
            SELECT v.id, v.clinic_id, v.slot_id, s.doctor_id, s.start_at, s.end_at, v.status, v.cause,
              v.source_visit_id, v.review_due_at
            FROM vacancy v JOIN slot s ON s.id = v.slot_id""";

    static final String OFFER = """
            SELECT id, clinic_id, vacancy_id, wait_entry_id, patient_id, reservation_id, channel, offered_at,
              expires_at, status, version FROM offer""";

    Optional<VacancyRow> vacancy(UUID id) {
        return jdbc.sql(VACANCY + " WHERE v.id = ?").param(id).query(this::mapVacancy).optional();
    }

    Optional<VacancyRow> openVacancyOnSlot(UUID slotId) {
        return jdbc.sql(VACANCY + " WHERE v.slot_id = ? AND v.status IN ('RECOVERY','REVIEW','PUBLIC')")
                .param(slotId).query(this::mapVacancy).optional();
    }

    Optional<OfferRow> offer(UUID id) {
        return jdbc.sql(OFFER + " WHERE id = ?").param(id).query(this::mapOffer).optional();
    }

    Optional<OfferRow> offerByReservation(UUID reservationId) {
        return jdbc.sql(OFFER + " WHERE reservation_id = ?").param(reservationId).query(this::mapOffer).optional();
    }

    boolean hasPendingOffer(UUID vacancyId) {
        return jdbc.sql("SELECT count(*) FROM offer WHERE vacancy_id = ? AND status = 'PENDING'").param(vacancyId)
                .query(Long.class).single() > 0;
    }

    /** Active entries for one doctor, with windows and the state of each EARLIER entry's original visit. */
    List<WaitEntry> activeEntries(UUID clinicId, UUID doctorId) {
        List<WaitEntry> raw = jdbc.sql("""
                SELECT w.id, w.patient_id, w.doctor_id, w.type, w.status, w.opted_in, w.range_from, w.range_to,
                  w.notice_minutes, w.channel, w.joined_at, w.original_visit_id, a.start_at, a.end_at, a.status
                FROM wait_entry w LEFT JOIN appointment a ON a.id = w.original_visit_id
                WHERE w.clinic_id = ? AND w.doctor_id = ? AND w.status = 'ACTIVE'""")
                .params(clinicId, doctorId).query((rs, n) -> entry(rs, List.of())).list();
        Map<UUID, List<LocalWindow>> windows = windows(raw.stream().map(WaitEntry::id).toList());
        return raw.stream().map(e -> withWindows(e, windows.getOrDefault(e.id(), List.of()))).toList();
    }

    boolean clinicActive(UUID clinicId) {
        return jdbc.sql("SELECT status = 'ACTIVE' FROM clinic WHERE id = ?").param(clinicId).query(Boolean.class).single();
    }

    Map<UUID, List<LocalWindow>> windows(Collection<UUID> entryIds) {
        Map<UUID, List<LocalWindow>> out = new HashMap<>();
        if (entryIds.isEmpty()) return out;
        jdbc.sql("SELECT entry_id, weekday, local_from, local_to FROM wait_window WHERE entry_id IN (:ids) "
                        + "ORDER BY weekday, local_from")
                .param("ids", List.copyOf(entryIds))
                .query((rs, n) -> {
                    out.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                            .add(new LocalWindow(DayOfWeek.of(rs.getInt(2)), rs.getTime(3).toLocalTime(),
                                    rs.getTime(4).toLocalTime()));
                    return null;
                }).list();
        return out;
    }

    /** Checks 8 to 11 inputs for each patient, as of now. */
    Map<UUID, PatientState> patientStates(Collection<UUID> patientIds) {
        Map<UUID, PatientState> out = new HashMap<>();
        for (UUID p : new HashSet<>(patientIds)) out.put(p, patientState(p));
        return out;
    }

    PatientState patientState(UUID patientId) {
        List<VisitInterval> visits = jdbc.sql("""
                SELECT id, start_at, end_at FROM appointment
                WHERE patient_id = ? AND status IN ('BOOKED','CHECKED_IN','IN_PROGRESS')""")
                .param(patientId)
                .query((rs, n) -> new VisitInterval(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(),
                        rs.getTimestamp(3).toInstant())).list();
        boolean live = jdbc.sql("SELECT count(*) FROM reservation WHERE patient_id = ? AND state = 'ACTIVE' AND expires_at > ?")
                .params(patientId, java.sql.Timestamp.from(time.now())).query(Long.class).single() > 0;
        List<String> counted = props.expiredOffersCountTowardLimit()
                ? List.of("PENDING", "ACCEPTED", "DECLINED", "EXPIRED")
                : List.of("PENDING", "ACCEPTED", "DECLINED");
        int today = jdbc.sql("""
                SELECT count(*) FROM offer WHERE patient_id = :p AND offered_local_date = :d AND status IN (:s)""")
                .param("p", patientId).param("d", time.today()).param("s", counted).query(Integer.class).single();
        return new PatientState(patientId, visits, live, today);
    }

    OfferHistory history(UUID vacancyId) {
        return new OfferHistory(new HashSet<>(jdbc.sql("SELECT patient_id FROM offer WHERE vacancy_id = ?")
                .param(vacancyId).query(UUID.class).list()));
    }

    // ---- mapping ------------------------------------------------------------------------------------------

    VacancyRow mapVacancy(ResultSet rs, int n) throws SQLException {
        return new VacancyRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getTimestamp(5).toInstant(), rs.getTimestamp(6).toInstant(),
                rs.getString(7), rs.getString(8), rs.getObject(9, UUID.class),
                rs.getTimestamp(10) == null ? null : rs.getTimestamp(10).toInstant());
    }

    OfferRow mapOffer(ResultSet rs, int n) throws SQLException {
        return new OfferRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getObject(6, UUID.class),
                rs.getString(7), rs.getTimestamp(8).toInstant(), rs.getTimestamp(9).toInstant(), rs.getString(10),
                rs.getInt(11));
    }

    private WaitEntry entry(ResultSet rs, List<LocalWindow> windows) throws SQLException {
        UUID original = rs.getObject(12, UUID.class);
        OriginalVisit ov = original == null ? null : new OriginalVisit(original, rs.getTimestamp(13).toInstant(),
                (int) java.time.Duration.between(rs.getTimestamp(13).toInstant(),
                        rs.getTimestamp(14).toInstant()).toMinutes(),
                "BOOKED".equals(rs.getString(15)));
        return new WaitEntry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                EntryType.valueOf(rs.getString(4)), EntryStatus.valueOf(rs.getString(5)), rs.getBoolean(6),
                rs.getDate(7).toLocalDate(), rs.getDate(8).toLocalDate(), windows, rs.getInt(9),
                Channel.valueOf(rs.getString(10)), rs.getTimestamp(11).toInstant(), ov);
    }

    private static WaitEntry withWindows(WaitEntry e, List<LocalWindow> w) {
        return new WaitEntry(e.id(), e.patientId(), e.doctorId(), e.type(), e.status(), e.optedIn(), e.rangeFrom(),
                e.rangeTo(), w, e.noticeMinutes(), e.channel(), e.joinedAt(), e.original());
    }
}
