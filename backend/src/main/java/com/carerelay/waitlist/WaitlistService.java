package com.carerelay.waitlist;

import com.carerelay.booking.BookingService;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiError;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.messaging.PatientMessenger;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.engine.Model.LocalWindow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Waiting-list entries (F25-F27). DECIDED (DEC-1): every entry names a doctor; an EARLIER entry copies doctor and
 * length from the booked visit; the body never carries a duration. Patients see only their own entries.
 */
@Service
public class WaitlistService {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final DecisionEventWriter audit;
    private final BookingService booking;
    private final WaitlistStore store;
    private final PatientMessenger messenger;

    public WaitlistService(JdbcClient jdbc, ClinicTime time, DecisionEventWriter audit, BookingService booking,
                           WaitlistStore store, PatientMessenger messenger) {
        this.messenger = messenger;
        this.jdbc = jdbc;
        this.time = time;
        this.audit = audit;
        this.booking = booking;
        this.store = store;
    }

    public record Window(int weekday, LocalTime from, LocalTime to) {}

    public record JoinRequest(UUID doctorId, LocalDate from, LocalDate to, List<Window> localWindows,
                              Integer noticeMinutes, String channel, UUID originalVisitId, UUID patientId, String purpose) {}

    public record PatchRequest(LocalDate from, LocalDate to, List<Window> localWindows, Integer noticeMinutes,
                               String channel, Boolean optedIn, Integer version) {}

    public record OriginalVisit(UUID id, OffsetDateTime startAt, String referenceCode) {}

    public record EntryView(UUID id, String type, String status, UUID doctorId, String doctorName, UUID patientId,
                            String patientAlias, LocalDate from, LocalDate to, List<Window> localWindows,
                            int noticeMinutes, String channel, boolean optedIn, OffsetDateTime joinedAt,
                            Integer durationMinutes, OriginalVisit originalVisit, UUID pendingOfferId, int version,
                            String whatsappNumber, String purpose) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public EntryView join(Actor actor, JoinRequest req) {
        UUID patientId = resolvePatient(actor, req.patientId());
        List<ApiError.FieldError> errors = new ArrayList<>();
        LocalDate today = time.today();
        UUID doctorId = req.doctorId();
        String type = "NEW";
        Integer duration = null;
        if (req.originalVisitId() != null) {
            record V(UUID doctor, String status, Instant start, Instant end) {}
            V v = jdbc.sql("SELECT doctor_id, status, start_at, end_at FROM appointment WHERE id = ? AND patient_id = ?")
                    .params(req.originalVisitId(), patientId)
                    .query((rs, n) -> new V(rs.getObject(1, UUID.class), rs.getString(2),
                            rs.getTimestamp(3).toInstant(), rs.getTimestamp(4).toInstant()))
                    .optional().orElseThrow(ApiException::notFound);
            if (!"BOOKED".equals(v.status()) || !v.start().isAfter(time.now())) {
                throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                        "Only an upcoming booked visit can ask for an earlier time.");
            }
            if (doctorId != null && !doctorId.equals(v.doctor())) {
                errors.add(new ApiError.FieldError("doctorId", "must be the doctor of the booked visit"));
            }
            doctorId = v.doctor();
            type = "EARLIER";
            duration = (int) java.time.Duration.between(v.start(), v.end()).toMinutes();
        }
        if (doctorId == null) errors.add(new ApiError.FieldError("doctorId", "choose a doctor"));
        else if (jdbc.sql("SELECT count(*) FROM doctor WHERE id = ? AND clinic_id = ? AND active")
                .params(doctorId, actor.clinicId()).query(Long.class).single() == 0) {
            errors.add(new ApiError.FieldError("doctorId", "unknown doctor"));
        }
        validateRange(req.from(), req.to(), today, errors);
        validateWindows(req.localWindows(), errors);
        int notice = req.noticeMinutes() == null ? 0 : req.noticeMinutes();
        if (notice < 0 || notice > 7 * 24 * 60) errors.add(new ApiError.FieldError("noticeMinutes", "0 to 10080"));
        String channel = req.channel() == null ? defaultChannel(patientId) : req.channel();
        checkChannel(channel, patientId, errors);
        if (!errors.isEmpty()) throw ApiException.invalid(errors);
        if ("EARLIER".equals(type) && jdbc.sql("SELECT count(*) FROM wait_entry WHERE original_visit_id = ? AND status = 'ACTIVE'")
                .param(req.originalVisitId()).query(Long.class).single() > 0) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.NAME_TAKEN,
                    "You are already asking for an earlier time for this visit.");
        }
        Instant now = time.now();
        String forType = type;
        UUID entryDoctor = doctorId;
        Integer minutes = duration;
        UUID id = onceADay(() -> jdbc.sql("""
                INSERT INTO wait_entry (clinic_id, patient_id, doctor_id, type, original_visit_id, duration_minutes,
                  range_from, range_to, notice_minutes, channel, purpose, joined_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                .params(actor.clinicId(), patientId, entryDoctor, forType, req.originalVisitId(), minutes, req.from(),
                        req.to(), notice, channel,
                        req.purpose() == null || req.purpose().isBlank() ? null : req.purpose().trim(), Timestamp.from(now))
                .query(UUID.class).single());
        writeWindows(id, req.localWindows());
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), patientId, "WAIT_ENTRY", id,
                "WAITLIST_JOINED", null, "ACTIVE", null, Map.of("type", type, "doctorId", doctorId.toString())));
        return get(actor, id);
    }

    @Transactional(readOnly = true)
    public List<EntryView> list(Actor actor, UUID patientId) {
        UUID owner = actor.isPatient() ? actor.patientId() : patientId;
        if (actor.isDoctor()) throw ApiException.forbidden();
        String where = owner == null ? " WHERE w.clinic_id = :clinic AND w.status = 'ACTIVE'"
                : " WHERE w.clinic_id = :clinic AND w.patient_id = :owner";
        var stmt = jdbc.sql(SELECT + where + " ORDER BY (w.status = 'ACTIVE') DESC, w.joined_at DESC LIMIT 200")
                .param("clinic", actor.clinicId());
        if (owner != null) stmt = stmt.param("owner", owner);
        List<EntryView> raw = stmt.query(this::map).list();
        Map<UUID, List<LocalWindow>> windows = store.windows(raw.stream().map(EntryView::id).toList());
        return raw.stream().map(e -> withWindows(e, windows.getOrDefault(e.id(), List.of()))).toList();
    }

    @Transactional(readOnly = true)
    public EntryView get(Actor actor, UUID id) {
        var stmt = jdbc.sql(SELECT + " WHERE w.id = :id AND w.clinic_id = :clinic"
                + (actor.isPatient() ? " AND w.patient_id = :p" : "")).param("id", id).param("clinic", actor.clinicId());
        if (actor.isPatient()) stmt = stmt.param("p", actor.patientId());
        if (actor.isDoctor()) throw ApiException.notFound();
        EntryView e = stmt.query(this::map).optional().orElseThrow(ApiException::notFound);
        return withWindows(e, store.windows(List.of(id)).getOrDefault(id, List.of()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public EntryView update(Actor actor, UUID id, PatchRequest p) {
        EntryView e = get(actor, id);
        if (!"ACTIVE".equals(e.status())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION, "This entry is closed.");
        }
        if (p.version() != null && p.version() != e.version()) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCode.STALE_VERSION,
                    "This entry changed in the meantime. Reload it.", null, "REFRESH", null);
        }
        List<ApiError.FieldError> errors = new ArrayList<>();
        LocalDate from = p.from() != null ? p.from() : e.from();
        LocalDate to = p.to() != null ? p.to() : e.to();
        if (p.from() != null || p.to() != null) validateRange(from, to, time.today(), errors);
        if (p.localWindows() != null) validateWindows(p.localWindows(), errors);
        int notice = p.noticeMinutes() != null ? p.noticeMinutes() : e.noticeMinutes();
        if (notice < 0 || notice > 7 * 24 * 60) errors.add(new ApiError.FieldError("noticeMinutes", "0 to 10080"));
        String channel = p.channel() != null ? p.channel() : e.channel();
        checkChannel(channel, e.patientId(), errors);
        if (!errors.isEmpty()) throw ApiException.invalid(errors);
        boolean optedIn = p.optedIn() != null ? p.optedIn() : e.optedIn();
        onceADay(() -> jdbc.sql("""
                UPDATE wait_entry SET range_from = ?, range_to = ?, notice_minutes = ?, channel = ?, opted_in = ?,
                  version = version + 1, updated_at = now() WHERE id = ?""")
                .params(from, to, notice, channel, optedIn, id).update());
        if (p.localWindows() != null) {
            jdbc.sql("DELETE FROM wait_window WHERE entry_id = ?").param(id).update();
            writeWindows(id, p.localWindows());
        }
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), e.patientId(), "WAIT_ENTRY", id,
                optedIn ? "WAITLIST_UPDATED" : "WAITLIST_OPTED_OUT", "ACTIVE", "ACTIVE", null, Map.of()));
        if (!optedIn) revokePending(actor, e);
        return get(actor, id);
    }

    /** Withdraw: entry WITHDRAWN, a pending offer is REVOKED and the engine moves to the next person. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withdraw(Actor actor, UUID id) {
        EntryView e = get(actor, id);
        if (!"ACTIVE".equals(e.status())) return;
        revokePending(actor, e);
        jdbc.sql("UPDATE wait_entry SET status = 'WITHDRAWN', closed_at = ?, version = version + 1, updated_at = now() "
                + "WHERE id = ? AND status = 'ACTIVE'").params(Timestamp.from(time.now()), id).update();
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), e.patientId(), "WAIT_ENTRY", id,
                "WAITLIST_WITHDRAWN", "ACTIVE", "WITHDRAWN", null, Map.of()));
    }

    private void revokePending(Actor actor, EntryView e) {
        Optional<UUID> reservation = jdbc.sql("SELECT reservation_id FROM offer WHERE wait_entry_id = ? AND status = 'PENDING'")
                .param(e.id()).query(UUID.class).optional();
        reservation.ifPresent(r -> booking.close(r, "REVOKED", actor.userId(), "ENTRY_WITHDRAWN"));
    }

    /** The patient sent STOP on WhatsApp: their place in the queue stays, staff ring them instead. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void switchToCalls(UUID patientId) {
        jdbc.sql("UPDATE wait_entry SET channel = 'CALL', version = version + 1, updated_at = now() "
                + "WHERE patient_id = ? AND channel = 'WHATSAPP' AND status = 'ACTIVE'").param(patientId).update();
    }

    private void checkChannel(String channel, UUID patientId, List<ApiError.FieldError> errors) {
        if (!List.of("INBOX", "CALL", "WHATSAPP").contains(channel)) {
            errors.add(new ApiError.FieldError("channel", "INBOX, CALL or WHATSAPP"));
        } else if ("WHATSAPP".equals(channel) && !messenger.canReach(patientId)) {
            errors.add(new ApiError.FieldError("channel", "this patient has no WhatsApp number or has not agreed to messages"));
        }
    }

    /** The constraint wait_once_per_doctor_and_day decides, so two requests at the same moment cannot both get in. */
    private static <T> T onceADay(java.util.function.Supplier<T> write) {
        try {
            return write.get();
        } catch (DataIntegrityViolationException e) {
            if (!String.valueOf(e.getMessage()).contains("wait_once_per_doctor_and_day")) throw e;
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ALREADY_WAITING,
                    "This patient is already on this doctor's waiting list for one of these days.");
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private UUID resolvePatient(Actor actor, UUID requested) {
        if (actor.isPatient()) {
            if (requested != null && !requested.equals(actor.patientId())) throw ApiException.notFound();
            return actor.patientId();
        }
        if (!actor.isAdmin()) throw ApiException.forbidden();
        if (requested == null) throw ApiException.invalid("patientId", "choose the patient");
        if (jdbc.sql("SELECT count(*) FROM patient WHERE id = ? AND clinic_id = ?").params(requested, actor.clinicId())
                .query(Long.class).single() == 0) throw ApiException.notFound();
        return requested;
    }

    private String defaultChannel(UUID patientId) {
        String channel = jdbc.sql("SELECT default_channel FROM patient WHERE id = ?").param(patientId)
                .query(String.class).single();
        return "WHATSAPP".equals(channel) && !messenger.canReach(patientId) ? "CALL" : channel;
    }

    private static void validateRange(LocalDate from, LocalDate to, LocalDate today, List<ApiError.FieldError> errors) {
        if (from == null) errors.add(new ApiError.FieldError("from", "choose the first day"));
        if (to == null) errors.add(new ApiError.FieldError("to", "choose the last day"));
        if (from == null || to == null) return;
        if (to.isBefore(from)) errors.add(new ApiError.FieldError("to", "must be on or after the first day"));
        if (to.isBefore(today)) errors.add(new ApiError.FieldError("to", "must not be in the past"));
        if (to.isAfter(today.plusDays(120))) errors.add(new ApiError.FieldError("to", "at most 120 days ahead"));
    }

    private static void validateWindows(List<Window> windows, List<ApiError.FieldError> errors) {
        if (windows == null) return;
        for (int i = 0; i < windows.size(); i++) {
            Window w = windows.get(i);
            if (w.weekday() < 1 || w.weekday() > 7) errors.add(new ApiError.FieldError("localWindows[" + i + "].weekday", "1 to 7"));
            if (w.from() == null || w.to() == null || !w.to().isAfter(w.from())) {
                errors.add(new ApiError.FieldError("localWindows[" + i + "].to", "must be after the start"));
            }
        }
    }

    private void writeWindows(UUID entryId, List<Window> windows) {
        if (windows == null) return;
        for (Window w : windows) {
            jdbc.sql("INSERT INTO wait_window (entry_id, weekday, local_from, local_to) VALUES (?, ?, ?, ?)")
                    .params(entryId, w.weekday(), w.from(), w.to()).update();
        }
    }

    private static final String SELECT = """
            SELECT w.id, w.type, w.status, w.doctor_id, d.display_name, w.patient_id, p.display_name, w.range_from,
              w.range_to, w.notice_minutes, w.channel, w.opted_in, w.joined_at, w.duration_minutes,
              a.id, a.start_at, a.reference_code,
              (SELECT o.id FROM offer o WHERE o.wait_entry_id = w.id AND o.status = 'PENDING'), w.version, p.whatsapp_number, w.purpose
            FROM wait_entry w JOIN doctor d ON d.id = w.doctor_id JOIN patient p ON p.id = w.patient_id
            LEFT JOIN appointment a ON a.id = w.original_visit_id""";

    private EntryView map(ResultSet rs, int n) throws SQLException {
        OriginalVisit ov = rs.getObject(15) == null ? null : new OriginalVisit(rs.getObject(15, UUID.class),
                time.local(rs.getTimestamp(16).toInstant()), rs.getString(17));
        return new EntryView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getObject(4, UUID.class),
                rs.getString(5), rs.getObject(6, UUID.class), rs.getString(7), rs.getDate(8).toLocalDate(),
                rs.getDate(9).toLocalDate(), List.of(), rs.getInt(10), rs.getString(11), rs.getBoolean(12),
                time.local(rs.getTimestamp(13).toInstant()), (Integer) rs.getObject(14), ov,
                rs.getObject(18, UUID.class), rs.getInt(19), rs.getString(20), rs.getString(21));
    }

    private static EntryView withWindows(EntryView e, List<LocalWindow> w) {
        return new EntryView(e.id(), e.type(), e.status(), e.doctorId(), e.doctorName(), e.patientId(),
                e.patientAlias(), e.from(), e.to(),
                w.stream().map(x -> new Window(x.day().getValue(), x.from(), x.to())).toList(), e.noticeMinutes(),
                e.channel(), e.optedIn(), e.joinedAt(), e.durationMinutes(), e.originalVisit(), e.pendingOfferId(),
                e.version(), e.whatsappNumber(), e.purpose());
    }
}
