package com.carerelay.waitlist.engine;

import java.time.Duration;
import java.time.ZoneId;

/**
 * The tunable numbers of the recovery policy. The live system builds it from configuration; the policy simulator
 * builds variants (e.g. a 5- or 15-minute offer window) and replays the same days with each.
 *
 * @param sharedQueue A-03: true puts NEW and EARLIER entries in one queue by join time
 */
public record RecoveryPolicy(Duration offerWindow, Duration bookingCutoff, Duration minReplyTime, int dailyOfferLimit,
                             ZoneId zone, boolean sharedQueue) {

    public static RecoveryPolicy defaults() {
        return new RecoveryPolicy(Duration.ofMinutes(10), Duration.ofMinutes(20), Duration.ofMinutes(3), 2,
                ZoneId.of("Asia/Kolkata"), true);
    }

    public RecoveryPolicy withOfferWindow(Duration window) {
        return new RecoveryPolicy(window, bookingCutoff, minReplyTime, dailyOfferLimit, zone, sharedQueue);
    }
}
