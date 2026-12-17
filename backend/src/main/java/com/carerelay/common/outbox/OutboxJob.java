package com.carerelay.common.outbox;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** A claimed outbox row, handed to the {@link JobHandler} registered for its event type. */
public record OutboxJob(UUID id, UUID clinicId, String eventType, String aggregateType, UUID aggregateId,
                        int revision, String dedupeKey, JsonNode payload, int attempts, Instant createdAt) {

    public UUID uuid(String field) {
        JsonNode n = payload.get(field);
        return n == null || n.isNull() ? null : UUID.fromString(n.asString());
    }

    public String text(String field) {
        JsonNode n = payload.get(field);
        return n == null || n.isNull() ? null : n.asString();
    }
}
