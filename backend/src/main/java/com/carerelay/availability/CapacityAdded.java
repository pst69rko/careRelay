package com.carerelay.availability;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Domain event: generation inserted new free slots for a doctor (publish, lift of an absence, nightly run).
 * With the F48 flag on, the waitlist module offers near-term ones to the waiting list first (A-02).
 */
public record CapacityAdded(UUID clinicId, UUID doctorId, List<NewSlot> slots) {
    public record NewSlot(UUID slotId, Instant start) {}
}
