package com.carerelay.booking;

import com.carerelay.common.error.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Row access and pessimistic locks for the booking module (JDBC, not JPA: we need exact SQL for SELECT ... FOR
 * UPDATE and range checks). Every lock method follows the fixed order of spec 14.3:
 * doctor rows, then patient rows, then slots, then reservations, then visits, then offers, vacancies and cases;
 * ids sorted inside each group, so two transactions can never wait for each other in a cycle (no deadlock).
 */
@Component
class BookingStore {
    private final JdbcClient jdbc;

    BookingStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record SlotRow(UUID id, UUID clinicId, UUID doctorId, UUID locationId, Instant start, Instant end, String status,
                   int version) {
        int minutes() { return (int) java.time.Duration.between(start, end).toMinutes(); }
    }

    record ReservationRow(UUID id, UUID clinicId, UUID slotId, UUID patientId, String kind, UUID priorVisitId,
                          UUID caseId, UUID actorId, Instant expiresAt, String state, Instant createdAt) {}

    record VisitRow(UUID id, UUID clinicId, UUID slotId, UUID patientId, UUID doctorId, Instant start, Instant end,
                    String status, UUID priorId, String referenceCode, String bookingChannel, int version) {
        int minutes() { return (int) java.time.Duration.between(start, end).toMinutes(); }
    }

    // ---- locks (fixed order) ------------------------------------------------------------------------------

    /** Doctor row lock (true when the doctor and the clinic take bookings): serializes bookings, schedule publication and absences for one doctor. */
    boolean lockDoctor(UUID doctorId) {
        return jdbc.sql("SELECT d.active AND c.status = 'ACTIVE' FROM doctor d JOIN clinic c ON c.id = d.clinic_id "
                        + "WHERE d.id = ? FOR UPDATE OF d").param(doctorId)
                .query(Boolean.class).optional().orElseThrow(ApiException::notFound);
    }

    void lockPatient(UUID patientId) {
        jdbc.sql("SELECT id FROM patient WHERE id = ? FOR UPDATE").param(patientId).query(UUID.class).optional()
                .orElseThrow(ApiException::notFound);
    }

    void lockPatients(Collection<UUID> patientIds) {
        patientIds.stream().distinct().sorted().forEach(this::lockPatient);
    }

    SlotRow lockSlot(UUID slotId) {
        return jdbc.sql(SLOT + " WHERE s.id = ? FOR UPDATE").param(slotId).query(this::slot).optional()
                .orElseThrow(ApiException::notFound);
    }

    List<SlotRow> lockSlots(Collection<UUID> slotIds) {
        return slotIds.stream().distinct().sorted().map(this::lockSlot).toList();
    }

    ReservationRow lockReservation(UUID id) {
        return jdbc.sql(RESV + " WHERE id = ? FOR UPDATE").param(id).query(this::reservation).optional()
                .orElseThrow(ApiException::notFound);
    }

    VisitRow lockVisit(UUID id) {
        return jdbc.sql(VISIT + " WHERE id = ? FOR UPDATE").param(id).query(this::visit).optional()
                .orElseThrow(ApiException::notFound);
    }

    // ---- reads --------------------------------------------------------------------------------------------

    Optional<SlotRow> findSlot(UUID clinicId, UUID slotId) {
        return jdbc.sql(SLOT + " WHERE s.id = ? AND s.clinic_id = ?").params(slotId, clinicId).query(this::slot)
                .optional();
    }

    Optional<ReservationRow> findReservation(UUID clinicId, UUID id) {
        return jdbc.sql(RESV + " WHERE id = ? AND clinic_id = ?").params(id, clinicId).query(this::reservation)
                .optional();
    }

    Optional<VisitRow> findVisit(UUID clinicId, UUID id) {
        return jdbc.sql(VISIT + " WHERE id = ? AND clinic_id = ?").params(id, clinicId).query(this::visit).optional();
    }

    boolean patientInClinic(UUID clinicId, UUID patientId) {
        return jdbc.sql("SELECT count(*) FROM patient WHERE id = ? AND clinic_id = ?").params(patientId, clinicId)
                .query(Long.class).single() > 0;
    }

    /** The account behind a patient; messages are addressed to it. */
    UUID patientUser(UUID patientId) {
        return jdbc.sql("SELECT user_id FROM patient WHERE id = ?").param(patientId).query(UUID.class).single();
    }

    /** ACTIVE reservations of a patient (normally at most one, by the partial unique index). */
    List<ReservationRow> activeReservationsOfPatient(UUID patientId) {
        return jdbc.sql(RESV + " WHERE patient_id = ? AND state = 'ACTIVE'").param(patientId)
                .query(this::reservation).list();
    }

    List<ReservationRow> activeReservationsOnSlot(UUID slotId) {
        return jdbc.sql(RESV + " WHERE slot_id = ? AND state = 'ACTIVE'").param(slotId).query(this::reservation).list();
    }

    List<ReservationRow> activeReservationsBoundTo(UUID priorVisitId) {
        return jdbc.sql(RESV + " WHERE prior_visit_id = ? AND state = 'ACTIVE'").param(priorVisitId)
                .query(this::reservation).list();
    }

    /** Active visits of the patient overlapping [start, end); touching is not overlapping (half-open). */
    List<VisitRow> overlappingActiveVisits(UUID patientId, Instant start, Instant end, UUID ignoreVisitId) {
        return jdbc.sql(VISIT + """
                 WHERE patient_id = ? AND status IN ('BOOKED','CHECKED_IN','IN_PROGRESS')
                   AND start_at < ? AND end_at > ? AND id <> COALESCE(?, '00000000-0000-0000-0000-000000000000'::uuid)""")
                .params(patientId, Timestamp.from(end), Timestamp.from(start), ignoreVisitId)
                .query(this::visit).list();
    }

    Optional<VisitRow> activeVisitOnSlot(UUID slotId) {
        return jdbc.sql(VISIT + " WHERE slot_id = ? AND status IN ('BOOKED','CHECKED_IN','IN_PROGRESS')")
                .param(slotId).query(this::visit).optional();
    }

    long holdsCreatedSince(UUID patientId, Instant since) {
        return jdbc.sql("SELECT count(*) FROM reservation WHERE patient_id = ? AND kind = 'HOLD' AND created_at >= ?")
                .params(patientId, Timestamp.from(since)).query(Long.class).single();
    }

    // ---- writes -------------------------------------------------------------------------------------------

    /**
     * Guarded slot transition: only moves the slot if it is currently in one of {@code from}. A joined time that becomes
     * AVAILABLE falls back into the times it was made of, so no caller has to remember to do that.
     */
    boolean moveSlot(UUID slotId, Collection<String> from, String to) {
        boolean moved = jdbc.sql("""
                UPDATE slot SET status = :to, version = version + 1, updated_at = now()
                WHERE id = :id AND status IN (:from)""")
                .param("to", to).param("id", slotId).param("from", List.copyOf(from)).update() == 1;
        if (moved && "AVAILABLE".equals(to)) split(slotId);
        return moved;
    }

    /**
     * Makes one longer time out of {@code first} and the free times right after it (ADR 0014). The neighbours are
     * retired and point at the first, so every rule that knows "one visit, one slot" keeps holding, the overlap
     * constraint included. The caller holds the doctor lock.
     *
     * @return the joined slot, or empty when the free times after it do not add up to exactly {@code minutes}
     */
    Optional<SlotRow> join(SlotRow first, int minutes) {
        if (first.minutes() == minutes) return Optional.of(first);
        Instant end = first.start().plus(java.time.Duration.ofMinutes(minutes));
        List<SlotRow> rest = jdbc.sql(SLOT + """
                 WHERE s.doctor_id = ? AND s.location_id = ? AND s.status = 'AVAILABLE' AND s.start_at >= ? AND s.end_at <= ?
                ORDER BY s.id FOR UPDATE""")
                .params(first.doctorId(), first.locationId(), Timestamp.from(first.end()), Timestamp.from(end))
                .query(this::slot).list();
        // free times of one doctor never overlap, so the right total means there is no gap
        if (first.minutes() + rest.stream().mapToInt(SlotRow::minutes).sum() != minutes) return Optional.empty();
        for (SlotRow r : rest) {
            jdbc.sql("UPDATE slot SET status = 'RETIRED', joined_into = ?, version = version + 1, updated_at = now() "
                    + "WHERE id = ?").params(first.id(), r.id()).update();
        }
        jdbc.sql("UPDATE slot SET own_end_at = end_at, end_at = ?, version = version + 1, updated_at = now() WHERE id = ?")
                .params(Timestamp.from(end), first.id()).update();
        return Optional.of(lockSlot(first.id()));
    }

    /** Undoes {@link #join}; nothing to do for an ordinary time. */
    private void split(UUID slotId) {
        int joined = jdbc.sql("UPDATE slot SET end_at = own_end_at, own_end_at = NULL WHERE id = ? AND own_end_at IS NOT NULL")
                .param(slotId).update();
        if (joined == 1) {
            jdbc.sql("UPDATE slot SET status = 'AVAILABLE', joined_into = NULL, version = version + 1, updated_at = now() "
                    + "WHERE joined_into = ? AND status = 'RETIRED'").param(slotId).update();
        }
    }

    void closeReservation(UUID id, String state, Instant at, String reason) {
        jdbc.sql("""
                UPDATE reservation SET state = ?, closed_at = ?, close_reason = ?, version = version + 1,
                  updated_at = now() WHERE id = ? AND state = 'ACTIVE'""")
                .params(state, Timestamp.from(at), reason, id).update();
    }

    void closeReservationConsumed(UUID id, Instant at) {
        jdbc.sql("""
                UPDATE reservation SET state = 'CONSUMED', closed_at = ?, version = version + 1, updated_at = now()
                WHERE id = ? AND state = 'ACTIVE'""").params(Timestamp.from(at), id).update();
    }

    /** Unlocked read of a reservation (to learn which slot to lock first). */
    ReservationRow lockReservationNoWaitPeek(UUID id) {
        return jdbc.sql(RESV + " WHERE id = ?").param(id).query(this::reservation).optional()
                .orElseThrow(ApiException::notFound);
    }

    void setVisitStatus(UUID id, String status, String outcomeCode, Instant at) {
        String stamp = switch (status) {
            case "CHECKED_IN" -> ", checked_in_at = :at";
            case "IN_PROGRESS" -> ", started_at = :at";
            case "COMPLETED", "LEFT_UNSEEN", "NO_SHOW" -> ", ended_at = :at";
            case "BOOKED" -> ", checked_in_at = NULL";
            default -> "";
        };
        jdbc.sql("UPDATE appointment SET status = :status, outcome_code = COALESCE(:outcome, outcome_code), "
                        + "version = version + 1, updated_at = now()" + stamp + " WHERE id = :id")
                .param("status", status).param("outcome", outcomeCode).param("at", Timestamp.from(at)).param("id", id)
                .update();
    }

    // ---- mapping ------------------------------------------------------------------------------------------

    static final String SLOT = """
            SELECT s.id, s.clinic_id, s.doctor_id, s.location_id, s.start_at, s.end_at, s.status, s.version
            FROM slot s
            """;
    static final String RESV = """
            SELECT id, clinic_id, slot_id, patient_id, kind, prior_visit_id, case_id, actor_id, expires_at, state,
              created_at FROM reservation
            """;
    static final String VISIT = """
            SELECT id, clinic_id, slot_id, patient_id, doctor_id, start_at, end_at, status, prior_id, reference_code,
              booking_channel, version FROM appointment
            """;

    SlotRow slot(ResultSet rs, int n) throws SQLException {
        return new SlotRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getTimestamp(5).toInstant(), rs.getTimestamp(6).toInstant(),
                rs.getString(7), rs.getInt(8));
    }

    ReservationRow reservation(ResultSet rs, int n) throws SQLException {
        return new ReservationRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getString(5),
                rs.getObject(6, UUID.class), rs.getObject(7, UUID.class), rs.getObject(8, UUID.class),
                rs.getTimestamp(9).toInstant(), rs.getString(10), rs.getTimestamp(11).toInstant());
    }

    VisitRow visit(ResultSet rs, int n) throws SQLException {
        return new VisitRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getTimestamp(6).toInstant(),
                rs.getTimestamp(7).toInstant(), rs.getString(8), rs.getObject(9, UUID.class), rs.getString(10),
                rs.getString(11), rs.getInt(12));
    }
}
