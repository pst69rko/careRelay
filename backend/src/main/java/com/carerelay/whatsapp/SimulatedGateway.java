package com.carerelay.whatsapp;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Sends nothing: the message is shown on the simulated phone. A number ending in 0000 is "not on WhatsApp". */
@Component
@ConditionalOnProperty(prefix = "carerelay.whatsapp", name = "mode", havingValue = "SIMULATED", matchIfMissing = true)
class SimulatedGateway implements WhatsAppGateway {

    @Override
    public Result send(Outgoing m) {
        if (m.to().value().endsWith("0000")) return new Result.Refused("This number is not on WhatsApp");
        return new Result.Accepted("sim-" + UUID.randomUUID(), true);
    }
}
