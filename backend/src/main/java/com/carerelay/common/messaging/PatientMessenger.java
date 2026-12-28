package com.carerelay.common.messaging;

import java.util.UUID;

/**
 * Port: the waiting list asks for an offer to be sent without knowing about WhatsApp. The whatsapp module provides the
 * adapter and itself depends on the waiting list (for replies), so this interface is what keeps the two from forming
 * a cycle (dependency inversion).
 */
public interface PatientMessenger {

    /** The patient has a number, agreed to messages and has not opted out. */
    boolean canReach(UUID patientId);

    /** Queues the offer with its Accept and No thanks buttons, in the caller's transaction. */
    void sendOffer(UUID clinicId, UUID patientId, UUID offerId);
}
