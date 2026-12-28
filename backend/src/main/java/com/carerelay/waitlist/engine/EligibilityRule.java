package com.carerelay.waitlist.engine;

import com.carerelay.waitlist.engine.Model.EntryStatus;
import com.carerelay.waitlist.engine.Model.EntryType;
import com.carerelay.waitlist.engine.Model.LocalWindow;
import com.carerelay.waitlist.engine.Model.OfferHistory;
import com.carerelay.waitlist.engine.Model.PatientState;
import com.carerelay.waitlist.engine.Model.Vacancy;
import com.carerelay.waitlist.engine.Model.VisitInterval;
import com.carerelay.waitlist.engine.Model.WaitEntry;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Chain of Responsibility (spec 8.3): each rule checks one thing and either excludes the candidate or passes it
 * on. {@link #CHAIN} is the eleven checks in the specified order; the first failure is the reason recorded in
 * the audit. Adding a rule is adding a class to the chain: the engine itself does not change (open/closed).
 */
@FunctionalInterface
public interface EligibilityRule {

    /** Everything a rule may look at. */
    record Candidate(WaitEntry entry, Vacancy vacancy, PatientState patient, OfferHistory history,
                     RecoveryPolicy policy) {}

    Optional<Exclusion> check(Candidate c);

    static EligibilityRule of(Exclusion reason, java.util.function.Predicate<Candidate> excluded) {
        return c -> excluded.test(c) ? Optional.of(reason) : Optional.empty();
    }

    List<EligibilityRule> CHAIN = List.of(
            of(Exclusion.ENTRY_INACTIVE, c -> c.entry().status() != EntryStatus.ACTIVE),
            of(Exclusion.OPTED_OUT, c -> !c.entry().optedIn()),
            of(Exclusion.DOCTOR_MISMATCH, c -> !c.entry().doctorId().equals(c.vacancy().doctorId())),
            // DECIDED: NEW entries accept any visit length from that doctor
            of(Exclusion.DURATION_MISMATCH, c -> c.entry().type() == EntryType.EARLIER
                    && c.entry().original().minutes() != c.vacancy().minutes()),
            of(Exclusion.OUTSIDE_DATE_RANGE, Rules::outsideDateRange),
            of(Exclusion.OUTSIDE_WINDOWS, Rules::outsideWindows),
            of(Exclusion.NOT_EARLIER, c -> c.entry().type() == EntryType.EARLIER
                    && (!c.entry().original().stillBooked()
                        || !c.vacancy().start().isBefore(c.entry().original().start()))),
            of(Exclusion.VISIT_CONFLICT, Rules::visitConflict),
            of(Exclusion.LIVE_RESERVATION, c -> c.patient().hasLiveReservation()),
            of(Exclusion.ALREADY_OFFERED,
                    c -> c.history().patientsAlreadyOffered().contains(c.entry().patientId())),
            of(Exclusion.DAILY_LIMIT, c -> c.patient().offersCountedToday() >= c.policy().dailyOfferLimit()));

    /** Runs the chain; empty means eligible. */
    static Optional<Exclusion> firstFailure(Candidate c) {
        return firstFailure(c, java.util.Set.of());
    }

    /** Runs the chain but lets the {@code waived} reasons pass, for a person who may judge those for themselves. */
    static Optional<Exclusion> firstFailure(Candidate c, java.util.Set<Exclusion> waived) {
        for (EligibilityRule rule : CHAIN) {
            Optional<Exclusion> r = rule.check(c);
            if (r.isPresent() && !waived.contains(r.get())) return r;
        }
        return Optional.empty();
    }

    final class Rules {
        private Rules() {}

        /** IST date of the vacancy start, never the UTC date (F8: 00:00 IST is 18:30 UTC the day before). */
        static boolean outsideDateRange(Candidate c) {
            LocalDate day = LocalDate.ofInstant(c.vacancy().start(), c.policy().zone());
            return day.isBefore(c.entry().rangeFrom()) || day.isAfter(c.entry().rangeTo());
        }

        static boolean outsideWindows(Candidate c) {
            List<LocalWindow> windows = c.entry().windows();
            if (windows.isEmpty()) return false;
            ZonedDateTime s = c.vacancy().start().atZone(c.policy().zone());
            ZonedDateTime e = c.vacancy().end().atZone(c.policy().zone());
            if (!s.toLocalDate().equals(e.toLocalDate()) && !e.toLocalTime().equals(LocalTime.MIDNIGHT)) return true;
            LocalTime from = s.toLocalTime();
            LocalTime to = e.toLocalTime();
            for (LocalWindow w : windows) {
                if (w.day() == s.getDayOfWeek() && !from.isBefore(w.from()) && !to.isAfter(w.to())) return false;
            }
            return true;
        }

        /** Half-open overlap; the EARLIER entry's own visit is ignored (it would be replaced). */
        static boolean visitConflict(Candidate c) {
            java.util.UUID ignore = c.entry().original() == null ? null : c.entry().original().id();
            for (VisitInterval v : c.patient().activeVisits()) {
                if (v.visitId().equals(ignore)) continue;
                if (v.start().isBefore(c.vacancy().end()) && c.vacancy().start().isBefore(v.end())) return true;
            }
            return false;
        }
    }
}
