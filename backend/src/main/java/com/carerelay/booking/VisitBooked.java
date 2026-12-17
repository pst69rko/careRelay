package com.carerelay.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Domain event: a visit was booked (hold confirmed, offer accepted, proposal accepted, walk-in assigned).
 * Published synchronously inside the booking transaction, so listeners (vacancy attribution, waitlist
 * fulfilment) commit or roll back together with the booking. {@code channel} is the appointment's booking_channel.
 */
public record VisitBooked(UUID clinicId, UUID visitId, UUID slotId, UUID patientId, UUID doctorId, Instant start,
                          Instant end, String channel, UUID priorVisitId, UUID reservationId, String reservationKind,
                          UUID actorId, boolean staffAssisted) {}
