package com.carerelay.waitlist;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.messaging.WhatsAppProperties;
import com.carerelay.waitlist.engine.RecoveryEngine;
import com.carerelay.waitlist.engine.RecoveryPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the pure engine with the configured policy (the engine itself knows nothing about Spring). */
@Configuration
class RecoveryConfig {
    @Bean
    RecoveryEngine recoveryEngine(CareRelayProperties p, WhatsAppProperties whatsapp) {
        return new RecoveryEngine(new RecoveryPolicy(p.offerWindow(), p.bookingCutoff(), p.minReplyTime(),
                p.offersPerPatientPerDay(), p.clinicZone(), p.sharedWaitlistQueue(), whatsapp.offerWindow(),
                new RecoveryPolicy.QuietHours(whatsapp.quietFrom(), whatsapp.quietTo())));
    }
}
