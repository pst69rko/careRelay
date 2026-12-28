package com.carerelay.waitlist.engine;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Input snapshots for the engine (spec 8.4, "Input snapshots (Java 21 records)"). Immutable values only. */
public final class Model {
    private Model() {}

    public enum EntryType { NEW, EARLIER }

    public enum Channel { INBOX, CALL, WHATSAPP }

    public enum EntryStatus { ACTIVE, FULFILLED, WITHDRAWN, EXPIRED }

    /** A-14: a weekday time window in clinic time; [from, to) must contain the whole visit. */
    public record LocalWindow(DayOfWeek day, LocalTime from, LocalTime to) {}

    /** The booked visit an EARLIER entry wants to bring forward. */
    public record OriginalVisit(UUID id, Instant start, int minutes, boolean stillBooked) {}

    public record WaitEntry(UUID id, UUID patientId, UUID doctorId, EntryType type, EntryStatus status,
                            boolean optedIn, LocalDate rangeFrom, LocalDate rangeTo, List<LocalWindow> windows,
                            int noticeMinutes, Channel channel, Instant joinedAt, OriginalVisit original) {
        public WaitEntry {
            windows = windows == null ? List.of() : List.copyOf(windows);
        }
    }

    public record Vacancy(UUID id, UUID slotId, UUID doctorId, Instant start, Instant end) {
        public int minutes() {
            return (int) java.time.Duration.between(start, end).toMinutes();
        }
    }

    public record VisitInterval(UUID visitId, Instant start, Instant end) {}

    /**
     * Live state of one patient, re-read under lock just before an offer is created (checks 8 to 11).
     * {@code offersCountedToday} already applies the A-04 counting rule.
     */
    public record PatientState(UUID patientId, List<VisitInterval> activeVisits, boolean hasLiveReservation,
                               int offersCountedToday) {
        public static PatientState empty(UUID patientId) {
            return new PatientState(patientId, List.of(), false, 0);
        }
    }

    public record OfferHistory(Set<UUID> patientsAlreadyOffered) {
        public static OfferHistory none() {
            return new OfferHistory(Set.of());
        }
    }
}
