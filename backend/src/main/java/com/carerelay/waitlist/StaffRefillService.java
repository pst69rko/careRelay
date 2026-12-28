package com.carerelay.waitlist;

import com.carerelay.booking.BookingService;
import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.messaging.PatientMessenger;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import com.carerelay.waitlist.WaitlistStore.VacancyRow;
import com.carerelay.waitlist.engine.Deadline;
import com.carerelay.waitlist.engine.Exclusion;
import com.carerelay.waitlist.engine.Model.Channel;
import com.carerelay.waitlist.engine.Model.OfferHistory;
import com.carerelay.waitlist.engine.Model.PatientState;
import com.carerelay.waitlist.engine.Model.WaitEntry;
import com.carerelay.waitlist.engine.RecoveryEngine;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The administrator gives a cancelled time to somebody on that doctor's waiting list (ADR 0015). The person is asked on
 * WhatsApp and the time is scheduled only when they say yes; until then it is reserved for them.
 *
 * <p>Everything after the choice is the machinery automatic recovery uses: the same exclusive reservation, the same
 * reply path and the same listeners. Only who chooses differs.
 */
@Service
public class StaffRefillService {
    private static final Set<String> CAN_BE_FILLED = Set.of("RECOVERY", "REVIEW", "PUBLIC");

    private final WaitlistStore store;
    private final RecoveryEngine engine;
    private final RecoveryCoordinator coordinator;
    private final BookingService booking;
    private final PatientMessenger messenger;
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final CareRelayProperties props;

    StaffRefillService(WaitlistStore store, RecoveryEngine engine, RecoveryCoordinator coordinator,
                       BookingService booking, PatientMessenger messenger, JdbcClient jdbc, ClinicTime time,
                       CareRelayProperties props) {
        this.store = store;
        this.engine = engine;
        this.coordinator = coordinator;
        this.booking = booking;
        this.messenger = messenger;
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
    }

    /** What the list says about one person: READY to ask, or why not (yet). */
    public enum Standing { READY, NO_ANSWER, SAID_NO, BUSY, NOT_POSSIBLE }

    /** @param fits the time lies inside the hours they can come; they may be asked either way */
    public record Candidate(UUID entryId, UUID patientId, String name, String whatsappNumber, String purpose,
                            List<WaitlistService.Window> localWindows, boolean fits, Standing standing) {}

    public record Asked(UUID offerId, UUID patientId, String name, String channel, OffsetDateTime askedAt,
                        OffsetDateTime expiresAt) {}

    public record Refill(UUID vacancyId, String status, OffsetDateTime startAt, OffsetDateTime endAt, UUID doctorId,
                         boolean open, Asked asked, List<Candidate> candidates, OffsetDateTime serverNow) {}

    @Transactional(readOnly = true)
    public Refill candidates(Actor actor, UUID vacancyId) {
        VacancyRow v = find(actor, vacancyId);
        Asked asked = jdbc.sql("""
                SELECT o.id, o.patient_id, p.display_name, o.channel, o.offered_at, o.expires_at FROM offer o
                JOIN patient p ON p.id = o.patient_id WHERE o.vacancy_id = ? AND o.status = 'PENDING'""").param(v.id())
                .query((rs, n) -> new Asked(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), time.local(rs.getTimestamp(5).toInstant()), time.local(rs.getTimestamp(6).toInstant())))
                .optional().orElse(null);
        return new Refill(v.id(), v.status(), time.local(v.start()), time.local(v.end()), v.doctorId(), isOpen(v), asked,
                people(v), time.serverNow());
    }

    /** How many people could be asked about this time right now; zero while somebody still has the question. */
    int waiting(UUID vacancyId) {
        VacancyRow v = store.vacancy(vacancyId).orElseThrow();
        if (!isOpen(v) || store.hasPendingOffer(v.id())) return 0;
        return (int) people(v).stream().filter(StaffRefillService::canBeAsked).count();
    }

    /** Reserves the time for this person and sends them the question. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Refill ask(Actor actor, UUID vacancyId, UUID entryId) {
        VacancyRow peek = find(actor, vacancyId);
        WaitEntry entry = store.activeEntries(peek.clinicId(), peek.doctorId()).stream()
                .filter(e -> e.id().equals(entryId)).findFirst().orElseThrow(ApiException::notFound);
        booking.lockForRecovery(peek.doctorId(), entry.patientId());
        VacancyRow v = store.vacancy(vacancyId).orElseThrow();
        if (!isOpen(v)) throw conflict("This time can no longer be given to somebody else.");
        if (store.hasPendingOffer(v.id())) {
            throw conflict("Somebody already has the question. Take it back before you ask another person.");
        }
        Optional<Exclusion> no = engine.exclusionForStaff(entry, v.snapshot(), store.patientState(entry.patientId()),
                answeredNo(v.id()));
        if (no.isPresent()) throw conflict(reason(no.get()));
        Instant now = time.now();
        Instant until = switch (engine.staffDeadline(now, v.start(), props.staffOfferWindow())) {
            case Deadline.OfferUntil(Instant at) -> at;
            default -> throw conflict("This time starts in a moment, so there is no time left to ask.");
        };
        Channel channel = messenger.canReach(entry.patientId()) ? Channel.WHATSAPP : entry.channel();
        coordinator.takeBack(v);
        coordinator.offer(v, entry, channel, until, now, actor.userId(), 0);
        return candidates(actor, vacancyId);
    }

    // ---- internals ------------------------------------------------------------------------------------------

    private boolean isOpen(VacancyRow v) {
        return CAN_BE_FILLED.contains(v.status()) && v.start().isAfter(time.now());
    }

    private static boolean canBeAsked(Candidate c) {
        return c.standing() == Standing.READY || c.standing() == Standing.NO_ANSWER;
    }

    /** The doctor's whole list: first those who can come at this time, then the rest, each in the order they joined. */
    private List<Candidate> people(VacancyRow v) {
        List<WaitEntry> entries = store.activeEntries(v.clinicId(), v.doctorId());
        if (entries.isEmpty()) return List.of();
        record Person(String name, String number, String purpose) {}
        Map<UUID, Person> who = jdbc.sql("""
                SELECT w.id, p.display_name, p.whatsapp_number, w.purpose FROM wait_entry w
                JOIN patient p ON p.id = w.patient_id WHERE w.id IN (:ids)""")
                .param("ids", entries.stream().map(WaitEntry::id).toList())
                .query((rs, n) -> Map.entry(rs.getObject(1, UUID.class),
                        new Person(rs.getString(2), rs.getString(3), rs.getString(4)))).list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<UUID, PatientState> states = store.patientStates(entries.stream().map(WaitEntry::patientId).toList());
        OfferHistory no = answeredNo(v.id());
        Set<UUID> asked = store.history(v.id()).patientsAlreadyOffered();
        return entries.stream().sorted(Comparator.comparing(WaitEntry::joinedAt).thenComparing(WaitEntry::id))
                .map(e -> {
                    Person p = who.get(e.id());
                    return new Candidate(e.id(), e.patientId(), p.name(), p.number(), p.purpose(),
                            e.windows().stream().map(w -> new WaitlistService.Window(w.day().getValue(), w.from(), w.to()))
                                    .toList(),
                            engine.fitsWindows(e, v.snapshot()),
                            standing(engine.exclusionForStaff(e, v.snapshot(), states.get(e.patientId()), no),
                                    asked.contains(e.patientId())));
                })
                .sorted(Comparator.comparing((Candidate c) -> !canBeAsked(c)).thenComparing(c -> !c.fits())).toList();
    }

    private static Standing standing(Optional<Exclusion> no, boolean askedBefore) {
        if (no.isEmpty()) return askedBefore ? Standing.NO_ANSWER : Standing.READY;
        return switch (no.get()) {
            case ALREADY_OFFERED -> Standing.SAID_NO;
            case VISIT_CONFLICT, LIVE_RESERVATION -> Standing.BUSY;
            default -> Standing.NOT_POSSIBLE;
        };
    }

    private OfferHistory answeredNo(UUID vacancyId) {
        return new OfferHistory(Set.copyOf(jdbc.sql("SELECT patient_id FROM offer WHERE vacancy_id = ? AND status = 'DECLINED'")
                .param(vacancyId).query(UUID.class).list()));
    }

    private static String reason(Exclusion e) {
        return switch (e) {
            case ALREADY_OFFERED -> "They already said no to this time.";
            case VISIT_CONFLICT -> "They have another visit at this time.";
            case LIVE_RESERVATION -> "They are being asked about another time. Wait for their answer.";
            case OUTSIDE_DATE_RANGE -> "They are waiting for other days.";
            default -> "This time does not suit what they are waiting for.";
        };
    }

    private VacancyRow find(Actor actor, UUID id) {
        return store.vacancy(id).filter(v -> v.clinicId().equals(actor.clinicId())).orElseThrow(ApiException::notFound);
    }

    private static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION, message, null, "REFRESH", null);
    }
}
