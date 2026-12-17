package com.carerelay.common.time;

import com.carerelay.common.CareRelayProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.springframework.stereotype.Component;

/** Converts between UTC instants (storage) and clinic-local dates and times (display, rules). */
@Component
public class ClinicTime {
    private final Clock clock;
    private final ZoneId zone;

    public ClinicTime(Clock clock, CareRelayProperties props) {
        this.clock = clock;
        this.zone = props.clinicZone();
    }

    public Instant now() {
        return clock.instant();
    }

    public ZoneId zone() {
        return zone;
    }

    public LocalDate today() {
        return LocalDate.ofInstant(now(), zone);
    }

    /** Start of the clinic-local day as a UTC instant (IST midnight is 18:30 UTC the day before). */
    public Instant startOfDay(LocalDate date) {
        return date.atStartOfDay(zone).toInstant();
    }

    public OffsetDateTime local(Instant instant) {
        return instant == null ? null : instant.atZone(zone).toOffsetDateTime();
    }

    private static final java.time.format.DateTimeFormatter LABEL =
            java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", java.util.Locale.ENGLISH);

    /** Human label for messages, e.g. "Thu 10 Jun 2027, 12:00 IST". */
    public String label(Instant instant) {
        return LABEL.format(instant.atZone(zone)) + " IST";
    }

    public LocalDate date(Instant instant) {
        return LocalDate.ofInstant(instant, zone);
    }

    public OffsetDateTime serverNow() {
        return local(now());
    }
}
