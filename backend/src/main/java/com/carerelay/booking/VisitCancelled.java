package com.carerelay.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Domain event: a visit was cancelled. {@code freed} tells the waitlist module what became of the time, so that module
 * never has to know the reasons.
 */
public record VisitCancelled(UUID clinicId, UUID visitId, UUID slotId, UUID patientId, UUID doctorId,
                             Instant start, Instant end, Freed freed, UUID actorId) {

    public enum Freed {
        /** The time can go to somebody else. */
        REFILL,
        /** Automatic recovery only (A-18): 20 minutes or less remain, so nobody is asked and staff are alerted. */
        LATE,
        /** The time has started or the doctor is not there: nothing to give away. */
        NONE
    }
}
