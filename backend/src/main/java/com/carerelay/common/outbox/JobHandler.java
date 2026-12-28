package com.carerelay.common.outbox;

import java.time.Duration;
import java.util.List;
import java.util.Set;

/**
 * Service provider interface for background work (Strategy pattern). Each business module registers handlers for
 * its own event types; the dispatcher in the delivery module finds them by type and never depends on the modules.
 *
 * <p>The dispatcher calls {@link #handle} inside a transaction that also marks the job DONE, so a handler's writes
 * and the job's completion commit together (idempotent delivery). Throwing an exception schedules a retry.
 */
public interface JobHandler {

    Set<String> eventTypes();

    /** Do the work. Return {@link Outcome#SKIPPED} when the work is no longer relevant (relevance recheck). */
    Outcome handle(OutboxJob job);

    /** Waiting times before each retry. A handler that calls a remote service may ask for more patience. */
    default List<Duration> retries(OutboxJob job, List<Duration> standard) {
        return standard;
    }

    /** Called once, in its own transaction, when every retry has failed. */
    default void onExhausted(OutboxJob job) {}

    enum Outcome { DONE, SKIPPED }
}
