package com.carerelay.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Domain event: a visit was replaced by a successor in one commit (patient move, EARLIER offer, case resolution).
 * {@code caseId} is set when the move resolves a disruption case; then the old slot stays BLOCKED, otherwise it
 * went to REVIEW and the waitlist module opens a MOVE_RELEASE vacancy for it.
 */
public record VisitMoved(UUID clinicId, UUID oldVisitId, UUID newVisitId, UUID oldSlotId, UUID patientId,
                         UUID doctorId, Instant oldStart, Instant newStart, UUID caseId, UUID actorId) {}
