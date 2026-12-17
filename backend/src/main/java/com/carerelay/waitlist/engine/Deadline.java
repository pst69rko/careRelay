package com.carerelay.waitlist.engine;

import java.time.Duration;
import java.time.Instant;

/** Result of the offer deadline rule (spec 8.2). A sealed interface: a switch over it must handle every case. */
public sealed interface Deadline {
    /** Offer until this hard instant. */
    record OfferUntil(Instant expiresAt) implements Deadline {}

    /** Less than the minimum reply time is left for this candidate; they keep their place for the next vacancy. */
    record Skip(Duration remaining) implements Deadline {}

    /** now is at or after start - cutoff: no offer can ever be made for this vacancy. */
    record CutoffPassed() implements Deadline {}
}
