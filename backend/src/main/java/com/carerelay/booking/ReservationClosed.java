package com.carerelay.booking;

import java.util.UUID;

/**
 * Domain event: an ACTIVE reservation (HOLD, OFFER or PROPOSAL) closed without being consumed: RELEASED, EXPIRED
 * or REVOKED. The waitlist module turns a closed OFFER into the next recovery step; the disruption module notes a
 * closed PROPOSAL on its case.
 */
public record ReservationClosed(UUID clinicId, UUID reservationId, String kind, UUID slotId, UUID patientId,
                                String state, UUID caseId) {}
