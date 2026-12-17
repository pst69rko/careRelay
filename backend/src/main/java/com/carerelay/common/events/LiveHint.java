package com.carerelay.common.events;

import java.util.UUID;

/**
 * "Something changed" hint for live updates (F45). Published for every audited state change; the live module
 * forwards it to connected browsers after commit, and the browser refetches. A hint never carries data, so a lost
 * hint costs nothing: a refresh always shows the authoritative state.
 */
public record LiveHint(UUID clinicId, String topic, UUID entityId) {}
