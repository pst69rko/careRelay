package com.carerelay.availability;

import com.carerelay.availability.ScheduleDtos.BreakDto;
import com.carerelay.availability.ScheduleDtos.ExceptionDto;
import com.carerelay.availability.ScheduleDtos.PreviewResult;
import com.carerelay.availability.ScheduleDtos.PublishResult;
import com.carerelay.availability.ScheduleDtos.RuleDto;
import com.carerelay.availability.ScheduleDtos.ScheduleRequest;
import com.carerelay.availability.ScheduleDtos.ScheduleView;
import com.carerelay.availability.ScheduleDtos.SlotRef;
import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiError;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Weekly rules, breaks and date exceptions, plus slot generation (F07-F11). Publication is serialized per doctor
 * by locking the doctor row; the slot exclusion constraint is the last line of defence.
 */
@Service
public class ScheduleService {
    private static final Logger log = LoggerFactory.getLogger(ScheduleService.class);

    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final DecisionEventWriter audit;
    private final org.springframework.context.ApplicationEventPublisher events;

    public ScheduleService(JdbcClient jdbc, ClinicTime time, CareRelayProperties props, DecisionEventWriter audit,
                           org.springframework.context.ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
        this.audit = audit;
        this.events = events;
    }

    record DoctorRow(UUID id, UUID clinicId, UUID defaultLocationId, int defaultDuration, int scheduleVersion,
                     boolean active) {}

    // ---- access ------------------------------------------------------------------------------------------

    /** Doctors may read and change only their own schedule; admins any doctor in their clinic. */
    private DoctorRow authorize(Actor actor, UUID doctorId, boolean lock) {
        if (!actor.isAdmin() && !(actor.isDoctor() && doctorId.equals(actor.doctorId()))) {
            throw ApiException.forbidden();
        }
        return findDoctor(actor.clinicId(), doctorId, lock).orElseThrow(ApiException::notFound);
    }

    private Optional<DoctorRow> findDoctor(UUID clinicId, UUID doctorId, boolean lock) {
        return jdbc.sql("""
                SELECT id, clinic_id, default_location_id, default_duration_minutes, schedule_version, active
                FROM doctor WHERE id = ? AND clinic_id = ?""" + (lock ? " FOR UPDATE" : ""))
                .params(doctorId, clinicId)
                .query((rs, n) -> new DoctorRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getInt(4), rs.getInt(5), rs.getBoolean(6)))
                .optional();
    }

    // ---- read --------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public ScheduleView get(Actor actor, UUID doctorId) {
        DoctorRow d = authorize(actor, doctorId, false);
        List<RuleDto> rules = loadRules(d.id()).stream().map(r -> new RuleDto(r.weekday(), r.start(), r.end(),
                r.effectiveFrom(), r.effectiveTo(), r.durationMinutes(), r.locationId(),
                r.breaks().stream().map(b -> new BreakDto(b.start(), b.end())).toList())).toList();
        List<ExceptionDto> exceptions = jdbc.sql("""
                SELECT id, kind, start_at, end_at, reason_code, absence_id FROM schedule_exception
                WHERE doctor_id = ? AND active ORDER BY start_at""").param(d.id())
                .query((rs, n) -> new ExceptionDto(rs.getObject(1, UUID.class), rs.getString(2),
                        time.local(rs.getTimestamp(3).toInstant()), time.local(rs.getTimestamp(4).toInstant()),
                        rs.getString(5), rs.getObject(6, UUID.class)))
                .list();
        return new ScheduleView(d.id(), d.scheduleVersion(), d.defaultDuration(), rules, exceptions);
    }

    // ---- preview and publish -----------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public PreviewResult preview(Actor actor, UUID doctorId, ScheduleRequest req) {
        DoctorRow d = authorize(actor, doctorId, false);
        Proposed p = toProposed(d, req);
        SlotGenerator.Plan plan = plan(d, p.rules(), p.closures());
        int booked = (int) plan.conflicts().stream().filter(c -> "BOOKED".equals(c.status())).count();
        return new PreviewResult(
                plan.toInsert().stream().map(c -> new SlotRef(null, time.local(c.start()), time.local(c.end()), "AVAILABLE")).toList(),
                plan.toRetire().stream().map(this::ref).toList(),
                plan.conflicts().stream().map(this::ref).toList(), booked, plan.unchanged());
    }

    /** F10: publish with If-Match. 412 when stale, 409 (with the list) when held/offered/booked times would go. */
    @Transactional
    public PublishResult publish(Actor actor, UUID doctorId, int expectedVersion, ScheduleRequest req) {
        DoctorRow d = authorize(actor, doctorId, true);
        if (d.scheduleVersion() != expectedVersion) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, ErrorCode.STALE_VERSION,
                    "The schedule was changed by someone else. Reload it and try again.", null, "REFRESH",
                    Map.of("scheduleVersion", d.scheduleVersion()));
        }
        Proposed p = toProposed(d, req);
        SlotGenerator.Plan plan = plan(d, p.rules(), p.closures());
        if (plan.hasConflicts()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.SCHEDULE_CONFLICT,
                    "These hours would remove times that are held, offered or booked. Choose a later start date "
                            + "or block the time with an absence.", null, null,
                    Map.of("conflicts", plan.conflicts().stream().map(this::ref).toList()));
        }
        int newVersion = d.scheduleVersion() + 1;
        replaceRules(d, p, newVersion);
        apply(d, plan);
        jdbc.sql("UPDATE doctor SET schedule_version = ?, updated_at = now() WHERE id = ?")
                .params(newVersion, d.id()).update();
        audit.write(new DecisionEventWriter.Event(d.clinicId(), actor.userId(), null, "DOCTOR_SCHEDULE", d.id(),
                "SCHEDULE_PUBLISHED", String.valueOf(d.scheduleVersion()), String.valueOf(newVersion), null,
                Map.of("added", plan.toInsert().size(), "retired", plan.toRetire().size())));
        return new PublishResult(newVersion, plan.toInsert().size(), plan.toRetire().size(), plan.unchanged());
    }

    /**
     * F11: keep the rolling horizon generated from the current rules. Conflicting slots are left as they are
     * (they can only appear if data was changed outside the publish path) and logged.
     */
    @Transactional
    public SlotGenerator.Plan regenerate(UUID clinicId, UUID doctorId) {
        DoctorRow d = findDoctor(clinicId, doctorId, true).orElseThrow(ApiException::notFound);
        if (!d.active()) return new SlotGenerator.Plan(List.of(), List.of(), List.of(), 0);
        SlotGenerator.Plan plan = plan(d, loadRules(d.id()), loadClosures(d.id(), null));
        if (plan.hasConflicts()) {
            log.warn("Doctor {} has {} slots that no longer match the rules; left unchanged", d.id(),
                    plan.conflicts().size());
        }
        apply(d, plan);
        return plan;
    }

    // ---- internals ---------------------------------------------------------------------------------------

    record Proposed(List<SlotGenerator.Rule> rules, List<ExceptionDto> manualExceptions,
                    List<SlotGenerator.Closure> closures) {}

    private Proposed toProposed(DoctorRow d, ScheduleRequest req) {
        List<SlotGenerator.Rule> rules = new ArrayList<>();
        for (RuleDto r : req.rules()) {
            UUID location = r.locationId() != null ? r.locationId() : d.defaultLocationId();
            rules.add(new SlotGenerator.Rule(null, r.weekday(), r.localStart(), r.localEnd(), r.effectiveFrom(),
                    r.effectiveTo(), r.durationMinutes() != null ? r.durationMinutes() : d.defaultDuration(), location,
                    r.breaks() == null ? List.of() : r.breaks().stream()
                            .map(b -> new SlotGenerator.Break(b.localStart(), b.localEnd())).toList()));
        }
        List<ApiError.FieldError> errors = new ArrayList<>(SlotGenerator.validate(rules).stream()
                .map(e -> new ApiError.FieldError(e[0], e[1])).toList());
        for (int i = 0; i < rules.size(); i++) {
            UUID loc = rules.get(i).locationId();
            boolean known = jdbc.sql("SELECT count(*) FROM location WHERE id = ? AND clinic_id = ?")
                    .params(loc, d.clinicId()).query(Long.class).single() > 0;
            if (!known) errors.add(new ApiError.FieldError("rules[" + i + "].locationId", "unknown location"));
        }
        List<ExceptionDto> manual = new ArrayList<>();
        List<ExceptionDto> given = req.exceptions() == null ? List.of() : req.exceptions();
        for (int i = 0; i < given.size(); i++) {
            ExceptionDto e = given.get(i);
            if (e.absenceId() != null || "LEAVE".equals(e.kind())) continue; // absence-owned rows are kept as stored
            if (!e.endAt().isAfter(e.startAt())) {
                errors.add(new ApiError.FieldError("exceptions[" + i + "].endAt", "must be after startAt"));
            }
            manual.add(e);
        }
        if (!errors.isEmpty()) throw ApiException.invalid(errors);
        List<SlotGenerator.Closure> closures = new ArrayList<>(loadClosures(d.id(), true));
        manual.forEach(e -> closures.add(new SlotGenerator.Closure(e.startAt().toInstant(), e.endAt().toInstant())));
        return new Proposed(rules, manual, closures);
    }

    private SlotGenerator.Plan plan(DoctorRow d, List<SlotGenerator.Rule> rules, List<SlotGenerator.Closure> closures) {
        Instant now = time.now();
        LocalDate today = time.today();
        Instant horizonEnd = time.startOfDay(today.plusDays(props.horizonDays()));
        List<SlotGenerator.Candidate> candidates =
                SlotGenerator.candidates(rules, closures, today, props.horizonDays(), time.zone(), now);
        List<SlotGenerator.Existing> existing = jdbc.sql("""
                SELECT id, start_at, end_at, location_id, status FROM slot
                WHERE doctor_id = ? AND status <> 'RETIRED' AND end_at > ? AND start_at < ?""")
                .params(d.id(), Timestamp.from(now), Timestamp.from(horizonEnd))
                .query((rs, n) -> new SlotGenerator.Existing(rs.getObject(1, UUID.class),
                        rs.getTimestamp(2).toInstant(), rs.getTimestamp(3).toInstant(),
                        rs.getObject(4, UUID.class), rs.getString(5)))
                .list();
        return SlotGenerator.diff(candidates, existing, now);
    }

    /** Retire first, then insert, so a replacement never collides with the row it replaces. */
    private void apply(DoctorRow d, SlotGenerator.Plan plan) {
        Timestamp now = Timestamp.from(time.now());
        for (SlotGenerator.Existing e : plan.toRetire()) {
            jdbc.sql("""
                    UPDATE slot SET status = 'RETIRED', retired_at = ?, version = version + 1, updated_at = now()
                    WHERE id = ? AND status = 'AVAILABLE'""").params(now, e.id()).update();
        }
        List<CapacityAdded.NewSlot> added = new ArrayList<>();
        for (SlotGenerator.Candidate c : plan.toInsert()) {
            UUID id = jdbc.sql("""
                    INSERT INTO slot (clinic_id, doctor_id, location_id, start_at, end_at, status, rule_id)
                    VALUES (?, ?, ?, ?, ?, 'AVAILABLE', ?) RETURNING id""")
                    .params(d.clinicId(), d.id(), c.locationId(), Timestamp.from(c.start()), Timestamp.from(c.end()),
                            c.ruleId())
                    .query(UUID.class).single();
            added.add(new CapacityAdded.NewSlot(id, c.start()));
        }
        if (!added.isEmpty()) events.publishEvent(new CapacityAdded(d.clinicId(), d.id(), added));
    }

    private void replaceRules(DoctorRow d, Proposed p, int newVersion) {
        jdbc.sql("UPDATE schedule_rule SET active = false, updated_at = now() WHERE doctor_id = ? AND active")
                .param(d.id()).update();
        List<SlotGenerator.Rule> saved = new ArrayList<>();
        for (SlotGenerator.Rule r : p.rules()) {
            UUID id = jdbc.sql("""
                    INSERT INTO schedule_rule (clinic_id, doctor_id, weekday, local_start, local_end, effective_from,
                      effective_to, duration_minutes, location_id, revision)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                    .params(d.clinicId(), d.id(), r.weekday(), r.start(), r.end(), r.effectiveFrom(), r.effectiveTo(),
                            r.durationMinutes(), r.locationId(), newVersion)
                    .query(UUID.class).single();
            for (SlotGenerator.Break b : r.breaks()) {
                jdbc.sql("INSERT INTO rule_break (rule_id, local_start, local_end) VALUES (?, ?, ?)")
                        .params(id, b.start(), b.end()).update();
            }
            saved.add(r);
        }
        jdbc.sql("""
                UPDATE schedule_exception SET active = false, updated_at = now()
                WHERE doctor_id = ? AND active AND absence_id IS NULL""").param(d.id()).update();
        for (ExceptionDto e : p.manualExceptions()) {
            jdbc.sql("""
                    INSERT INTO schedule_exception (clinic_id, doctor_id, kind, start_at, end_at, reason_code)
                    VALUES (?, ?, ?, ?, ?, ?)""")
                    .params(d.clinicId(), d.id(), e.kind(), Timestamp.from(e.startAt().toInstant()),
                            Timestamp.from(e.endAt().toInstant()), e.reasonCode())
                    .update();
        }
    }

    List<SlotGenerator.Rule> loadRules(UUID doctorId) {
        Map<UUID, List<SlotGenerator.Break>> breaks = new HashMap<>();
        jdbc.sql("""
                SELECT b.rule_id, b.local_start, b.local_end FROM rule_break b
                JOIN schedule_rule r ON r.id = b.rule_id WHERE r.doctor_id = ? AND r.active ORDER BY b.local_start""")
                .param(doctorId)
                .query((rs, n) -> {
                    breaks.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                            .add(new SlotGenerator.Break(rs.getTime(2).toLocalTime(), rs.getTime(3).toLocalTime()));
                    return null;
                }).list();
        return jdbc.sql("""
                SELECT r.id, r.weekday, r.local_start, r.local_end, r.effective_from, r.effective_to,
                  r.duration_minutes, COALESCE(r.location_id, d.default_location_id)
                FROM schedule_rule r JOIN doctor d ON d.id = r.doctor_id
                WHERE r.doctor_id = ? AND r.active ORDER BY r.weekday, r.local_start""")
                .param(doctorId)
                .query((rs, n) -> {
                    UUID id = rs.getObject(1, UUID.class);
                    return new SlotGenerator.Rule(id, rs.getInt(2), rs.getTime(3).toLocalTime(),
                            rs.getTime(4).toLocalTime(), rs.getDate(5).toLocalDate(),
                            rs.getDate(6) == null ? null : rs.getDate(6).toLocalDate(), rs.getInt(7),
                            rs.getObject(8, UUID.class), breaks.getOrDefault(id, List.of()));
                }).list();
    }

    /** Active closures. {@code absenceOnly} limits to rows owned by absences (kept when a schedule is replaced). */
    private List<SlotGenerator.Closure> loadClosures(UUID doctorId, Boolean absenceOnly) {
        String extra = Boolean.TRUE.equals(absenceOnly) ? " AND absence_id IS NOT NULL" : "";
        return jdbc.sql("SELECT start_at, end_at FROM schedule_exception WHERE doctor_id = ? AND active" + extra)
                .param(doctorId)
                .query((rs, n) -> new SlotGenerator.Closure(rs.getTimestamp(1).toInstant(),
                        rs.getTimestamp(2).toInstant()))
                .list();
    }

    private SlotRef ref(SlotGenerator.Existing e) {
        return new SlotRef(e.id(), time.local(e.start()), time.local(e.end()), e.status());
    }
}
