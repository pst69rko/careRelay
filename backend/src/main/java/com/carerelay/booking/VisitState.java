package com.carerelay.booking;

import com.carerelay.common.security.Role;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * State pattern for the visit lifecycle (spec 7.3). Each state knows which states it may move to; each manual
 * transition carries the role allowed to make it and a time guard. {@link #canMoveTo} answers the question for
 * every pair, so "every other pair returns 409" is a property of this enum, not of scattered if-statements.
 *
 * <p>Service-only transitions (MOVED, DISRUPTED, CANCELLED_PATIENT) are valid state changes but cannot be asked
 * for through the transition endpoint: they belong to the booking, cancel and absence commands.
 */
public enum VisitState {
    BOOKED, CHECKED_IN, IN_PROGRESS, COMPLETED, CANCELLED_PATIENT, CANCELLED_PROVIDER, MOVED, NO_SHOW, DISRUPTED,
    LEFT_UNSEEN;

    /** Time facts a guard may use. */
    public record Clock(Instant now, Instant start, Instant end, Duration checkinEarly) {}

    /** A manual transition: who may make it and when. */
    public record Transition(VisitState from, VisitState to, Role role, Guard guard, String rule) {}

    @FunctionalInterface
    public interface Guard {
        boolean allows(Clock c);
    }

    private static final Guard STARTED = c -> !c.now().isBefore(c.start());
    private static final String STARTED_RULE = "a visit can be completed once its start time has come";

    /**
     * The clinic's screens show three statuses, so the everyday path is BOOKED to COMPLETED in one step. The steps in
     * between (check-in, with the doctor) stay available to a client that wants them.
     */
    private static final List<Transition> MANUAL = List.of(
            new Transition(BOOKED, CHECKED_IN, Role.ADMIN,
                    c -> !c.now().isBefore(c.start().minus(c.checkinEarly())) && c.now().isBefore(c.end()),
                    "check-in opens 30 minutes before the start and closes at the scheduled end"),
            new Transition(CHECKED_IN, BOOKED, Role.ADMIN, c -> c.now().isBefore(c.end()),
                    "check-in can be undone until the scheduled end"),
            new Transition(CHECKED_IN, IN_PROGRESS, Role.DOCTOR, c -> true, ""),
            new Transition(IN_PROGRESS, COMPLETED, Role.DOCTOR, c -> true, ""),
            new Transition(BOOKED, COMPLETED, Role.ADMIN, STARTED, STARTED_RULE),
            new Transition(CHECKED_IN, COMPLETED, Role.ADMIN, STARTED, STARTED_RULE),
            new Transition(IN_PROGRESS, COMPLETED, Role.ADMIN, STARTED, STARTED_RULE),
            new Transition(BOOKED, COMPLETED, Role.DOCTOR, STARTED, STARTED_RULE),
            new Transition(CHECKED_IN, LEFT_UNSEEN, Role.ADMIN, c -> true, ""),
            new Transition(CHECKED_IN, CANCELLED_PROVIDER, Role.ADMIN, c -> true, ""),
            new Transition(BOOKED, NO_SHOW, Role.ADMIN, c -> !c.now().isBefore(c.end()),
                    "a no-show can only be recorded after the scheduled end"));

    /** Every allowed state change, manual or service-driven. */
    public Set<VisitState> next() {
        return switch (this) {
            case BOOKED -> EnumSet.of(CHECKED_IN, COMPLETED, CANCELLED_PATIENT, CANCELLED_PROVIDER, MOVED,
                    NO_SHOW, DISRUPTED);
            case CHECKED_IN -> EnumSet.of(BOOKED, IN_PROGRESS, COMPLETED, LEFT_UNSEEN, CANCELLED_PATIENT,
                    CANCELLED_PROVIDER, NO_SHOW);
            case IN_PROGRESS -> EnumSet.of(COMPLETED, CANCELLED_PATIENT, CANCELLED_PROVIDER, NO_SHOW);
            case DISRUPTED -> EnumSet.of(MOVED, CANCELLED_PROVIDER);
            default -> EnumSet.noneOf(VisitState.class); // terminal
        };
    }

    public boolean canMoveTo(VisitState target) {
        return next().contains(target);
    }

    /** Holds its time: the visit is still to happen, or is happening. */
    public boolean isActive() {
        return this == BOOKED || this == CHECKED_IN || this == IN_PROGRESS;
    }

    /** Ended without the patient being seen, whoever the reason was. */
    public boolean wasCancelled() {
        return this == CANCELLED_PATIENT || this == CANCELLED_PROVIDER || this == NO_SHOW || this == LEFT_UNSEEN;
    }

    public boolean isTerminal() {
        return next().isEmpty();
    }

    /** The rule for this role, or any role's rule so that the caller can answer "not you" rather than "impossible". */
    public Optional<Transition> manualTo(VisitState target, Role role) {
        List<Transition> found = MANUAL.stream().filter(t -> t.from() == this && t.to() == target).toList();
        return found.stream().filter(t -> t.role() == role).findFirst().or(() -> found.stream().findFirst());
    }

    public static List<Transition> manualTransitions() {
        return MANUAL;
    }
}
