package com.carerelay.booking;

import java.util.UUID;

/**
 * Port (hexagonal architecture, dependency inversion): booking needs to know whether a disruption case is open
 * for a visit before it lets staff move that visit, but booking must not depend on the disruption module (that
 * would be a cycle). Booking owns this interface; the disruption module implements it.
 */
public interface DisruptionCaseGuard {
    /** True when {@code caseId} is an OPEN case of this clinic whose source visit is {@code visitId}. */
    boolean isOpenCaseFor(UUID clinicId, UUID caseId, UUID visitId);
}
