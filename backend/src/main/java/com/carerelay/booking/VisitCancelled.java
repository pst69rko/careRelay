package com.carerelay.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Domain event: a patient (or staff on their behalf) cancelled a visit. {@code late} is true when 20 minutes or
 * less remained (A-18): the waitlist module then records a CLOSED_LATE vacancy and alerts staff instead of
 * starting recovery.
 */
public record VisitCancelled(UUID clinicId, UUID visitId, UUID slotId, UUID patientId, UUID doctorId,
                             Instant start, Instant end, boolean late, UUID actorId) {}
