package com.carerelay.booking;

import java.time.Instant;

/**
 * Template Method for every booking write (spec 14.3). The skeleton is fixed and final:
 *
 * <ol>
 *   <li>{@link #discover()}: read, without locks, which rows the command touches (and authorise: a hidden record
 *       is a 404 before anything is locked);</li>
 *   <li>{@link #lock(Object)}: lock them in the global order doctor, patient, slots, reservations, visits;</li>
 *   <li>re-read the clock <i>after</i> the locks (a request that waited for a lock must not use a stale "now");</li>
 *   <li>{@link #guard(Object, Instant)}: check every rule against the locked, current rows;</li>
 *   <li>{@link #apply(Object, Instant)}: write business rows, audit and outbox in the caller's transaction.</li>
 * </ol>
 * Subclasses only fill in the steps, so no command can forget to lock or to re-read the clock.
 *
 * @param <T> what the command discovered and locked
 * @param <R> the command result
 */
abstract class BookingCommand<T, R> {
    private final java.util.function.Supplier<Instant> clock;

    BookingCommand(java.util.function.Supplier<Instant> clock) {
        this.clock = clock;
    }

    final R run() {
        T target = discover();
        T locked = lock(target);
        Instant now = clock.get();
        guard(locked, now);
        return apply(locked, now);
    }

    protected abstract T discover();

    protected abstract T lock(T target);

    protected abstract void guard(T target, Instant now);

    protected abstract R apply(T target, Instant now);
}
