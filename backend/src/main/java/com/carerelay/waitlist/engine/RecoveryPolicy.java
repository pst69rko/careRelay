package com.carerelay.waitlist.engine;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;

/**
 * The tunable numbers of the recovery policy. The live system builds it from configuration; the policy simulator
 * builds variants (e.g. a 5- or 15-minute offer window) and replays the same days with each.
 *
 * @param sharedQueue A-03: true puts NEW and EARLIER entries in one queue by join time
 * @param whatsappWindow reply time for a WhatsApp offer: longer, because the patient is not looking at an app
 * @param quiet the hours in which no WhatsApp offer is sent
 */
public record RecoveryPolicy(Duration offerWindow, Duration bookingCutoff, Duration minReplyTime, int dailyOfferLimit,
                             ZoneId zone, boolean sharedQueue, Duration whatsappWindow, QuietHours quiet) {

    /** A daily period in clinic time; {@code from} after {@code to} means it runs past midnight. */
    public record QuietHours(LocalTime from, LocalTime to) {
        public static final QuietHours NONE = new QuietHours(LocalTime.MIDNIGHT, LocalTime.MIDNIGHT);

        /** @return when the quiet period that contains {@code now} ends, or empty outside it */
        Optional<Instant> endAfter(Instant now, ZoneId zone) {
            if (from.equals(to)) return Optional.empty();
            ZonedDateTime local = now.atZone(zone);
            LocalTime t = local.toLocalTime();
            boolean overnight = from.isAfter(to);
            boolean late = !t.isBefore(from);
            boolean early = t.isBefore(to);
            if (overnight ? !(late || early) : !(late && early)) return Optional.empty();
            LocalDate day = overnight && late ? local.toLocalDate().plusDays(1) : local.toLocalDate();
            return Optional.of(day.atTime(to).atZone(zone).toInstant());
        }
    }

    public RecoveryPolicy(Duration offerWindow, Duration bookingCutoff, Duration minReplyTime, int dailyOfferLimit,
                          ZoneId zone, boolean sharedQueue) {
        this(offerWindow, bookingCutoff, minReplyTime, dailyOfferLimit, zone, sharedQueue, offerWindow, QuietHours.NONE);
    }

    Duration windowFor(Model.Channel channel) {
        return channel == Model.Channel.WHATSAPP ? whatsappWindow : offerWindow;
    }

    public static RecoveryPolicy defaults() {
        return new RecoveryPolicy(Duration.ofMinutes(10), Duration.ofMinutes(20), Duration.ofMinutes(3), 2,
                ZoneId.of("Asia/Kolkata"), true);
    }

    public RecoveryPolicy withOfferWindow(Duration window) {
        return new RecoveryPolicy(window, bookingCutoff, minReplyTime, dailyOfferLimit, zone, sharedQueue, whatsappWindow, quiet);
    }
}
