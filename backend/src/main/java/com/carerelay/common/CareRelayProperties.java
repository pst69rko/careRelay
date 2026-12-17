package com.carerelay.common;

import java.time.Duration;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration defaults from build spec section 23.1. Only the values used so far are bound;
 * later weeks add the rest (hold TTL, offer window, outbox, ...).
 */
@ConfigurationProperties("carerelay")
public record CareRelayProperties(
        @DefaultValue("Asia/Kolkata") ZoneId clinicZone,
        @DefaultValue("CareRelay Demo Clinic") String defaultClinicName,
        @DefaultValue("28") int horizonDays,
        @DefaultValue("30") int defaultDurationMinutes,
        @DefaultValue("20m") Duration bookingCutoff,
        @DefaultValue("50") int searchPageSize,
        @DefaultValue RateLimits rateLimits,
        @DefaultValue Demo demo) {

    public record RateLimits(
            @DefaultValue("5") int loginFailures,
            @DefaultValue("5m") Duration loginLock) {}

    public record Demo(
            @DefaultValue("false") boolean enabled,
            String password) {}
}
