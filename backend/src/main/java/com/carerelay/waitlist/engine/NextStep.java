package com.carerelay.waitlist.engine;

import com.carerelay.waitlist.engine.Model.Channel;
import com.carerelay.waitlist.engine.Model.WaitEntry;
import java.time.Instant;
import java.util.List;

/** The engine's decision for a vacancy (spec 8.4). The coordinator performs the side effects. */
public sealed interface NextStep {
    record MakeOffer(WaitEntry entry, Instant expiresAt, Channel channel, List<WaitEntry> skipped) implements NextStep {}

    record ReleaseToPublic(List<WaitEntry> skipped) implements NextStep {}

    /** Quiet hours: the next candidate would be woken by a WhatsApp message, so decide again at {@code at}. */
    record WaitUntil(Instant at) implements NextStep {}

    /** The booking cutoff passed with no taker: stay hidden, close UNFILLED at start (A-24). */
    record AwaitStartThenUnfilled() implements NextStep {}

    record CloseUnfilled() implements NextStep {}
}
