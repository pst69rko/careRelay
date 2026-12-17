package com.carerelay.booking;

import java.util.List;
import java.util.UUID;

/** Domain event: an absence blocked these slots. Open vacancies on them must be revoked (never re-offered). */
public record SlotsBlocked(UUID clinicId, UUID doctorId, List<UUID> slotIds) {}
