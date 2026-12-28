package com.carerelay.whatsapp;

import com.carerelay.common.messaging.PhoneNumber;
import java.util.List;
import java.util.UUID;

/** Adapter interface: what CareRelay needs from any WhatsApp provider. */
interface WhatsAppGateway {

    /** @param template null for a free-text reply */
    record Outgoing(UUID id, PhoneNumber to, MessageTemplate template, List<String> params, String body) {}

    sealed interface Result {
        /** @param delivered true when the provider already knows it arrived (only the simulation does) */
        record Accepted(String providerId, boolean delivered) implements Result {}

        /** The message can never arrive, e.g. the number is not on WhatsApp. Trying again would not help. */
        record Refused(String reason) implements Result {}
    }

    /** @throws ProviderUnavailableException for anything that may work later; the outbox retries */
    Result send(Outgoing message);

    class ProviderUnavailableException extends RuntimeException {
        ProviderUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
