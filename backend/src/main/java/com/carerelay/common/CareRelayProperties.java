package com.carerelay.common;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration defaults from build spec section 23.1, bound type-safely (Spring Boot {@code @ConfigurationProperties}
 * on a record). The five open product guesses (A-01, A-02, A-03, A-04, A-05) are all plain values here, so changing a
 * decision is a one-line config change, not a code change.
 */
@ConfigurationProperties("carerelay")
public record CareRelayProperties(
        @DefaultValue("Asia/Kolkata") ZoneId clinicZone,
        @DefaultValue("CareRelay Demo Clinic") String defaultClinicName,
        @DefaultValue("28") int horizonDays,
        @DefaultValue("30") int defaultDurationMinutes,
        @DefaultValue("20m") Duration bookingCutoff,
        @DefaultValue("5m") Duration holdTtl,
        @DefaultValue("10m") Duration offerWindow,
        /* A-05: an offer still goes out with exactly this much time left; strictly less is skipped. */
        @DefaultValue("3m") Duration minReplyTime,
        /* A-04: offers per patient per IST day (PENDING, ACCEPTED, DECLINED, EXPIRED count). */
        @DefaultValue("2") int offersPerPatientPerDay,
        /* A-04: whether EXPIRED offers count toward the daily limit. */
        @DefaultValue("true") boolean expiredOffersCountTowardLimit,
        /* A-03: NEW and EARLIER entries share one queue per doctor (false = EARLIER entries rank after NEW). */
        @DefaultValue("true") boolean sharedWaitlistQueue,
        @DefaultValue("30m") Duration checkinEarly,
        @DefaultValue("60m") Duration overdueVisitAfterEnd,
        /* A-01: freed (moved-away) slots wait this long for staff review, then go public automatically. */
        @DefaultValue("30m") Duration reviewDeadline,
        /* A-02: near-term new capacity window (only used when features.nearTermCapacityToWaitlist is on). */
        @DefaultValue("7") int nearTermCapacityDays,
        /* one reminder, this long before the visit */
        @DefaultValue("1h") Duration reminderBefore,
        /* who gives a cancelled time to somebody on the waiting list */
        @DefaultValue("STAFF") RecoveryMode recoveryMode,
        /* how long a patient has to answer when staff asked them; never past the start of the time */
        @DefaultValue("2h") Duration staffOfferWindow,
        @DefaultValue("24h") Duration requestResultTtl,
        @DefaultValue("24h") Duration proposalTtl,
        @DefaultValue("50") int searchPageSize,
        /* Turns the @Scheduled workers on or off (tests drive them by hand). */
        @DefaultValue("true") boolean workersEnabled,
        @DefaultValue Features features,
        @DefaultValue Outbox outbox,
        @DefaultValue RateLimits rateLimits,
        @DefaultValue Demo demo) {

    /** STAFF: the administrator chooses who to ask. AUTOMATIC: the engine asks people in queue order (spec section 8). */
    public enum RecoveryMode { STAFF, AUTOMATIC }

    /** Feature flags (Strategy-like switches for P1 behaviour). */
    public record Features(
            @DefaultValue("false") boolean nearTermCapacityToWaitlist,
            @DefaultValue("true") boolean sse,
            @DefaultValue("true") boolean walkins,
            @DefaultValue("true") boolean proposals,
            @DefaultValue("false") boolean email,
            /* The patient role as a whole: registration, sign-in and existing tokens. Off = clinic-only product. */
            @DefaultValue("true") boolean patientApp,
            /* Find a doctor: the public front page. Separate from the patient role, so it can stay on without it. */
            @DefaultValue("true") boolean publicSearch) {}

    public record Outbox(
            @DefaultValue("25") int batch,
            @DefaultValue("30s") Duration lease,
            @DefaultValue({"15s", "60s"}) List<Duration> retries) {}

    public record RateLimits(
            @DefaultValue("5") int loginFailures,
            @DefaultValue("5m") Duration loginLock,
            @DefaultValue("10") int holdsPer10m,
            /* public endpoints, per client address */
            @DefaultValue("20") int publicWritesPerHour,
            @DefaultValue("120") int publicReadsPerMinute) {}

    public record Demo(
            @DefaultValue("false") boolean enabled,
            String password,
            @DefaultValue("false") boolean clockControls) {}
}
