package com.carerelay.delivery;

import java.util.UUID;

/**
 * Adapter pattern: one interface for every way a message can reach a person. The simulated inbox is always on;
 * the sandbox email adapter (P1, F47) is switched on by a feature flag. A real SMS or email provider would be one
 * more implementation; the notification handler never changes.
 */
public interface DeliveryChannel {
    record Message(UUID clinicId, UUID recipientUserId, String eventKey, String kind, String title, String body,
                   String link) {}

    String name();

    boolean enabled();

    void deliver(Message m);
}
