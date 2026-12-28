package com.carerelay.common.messaging;

import java.time.Duration;
import java.time.LocalTime;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * WhatsApp settings. SIMULATED shows every message inside the app and lets staff tap the patient's buttons; CLOUD talks
 * to Meta's Cloud API and needs the four values below it.
 */
@ConfigurationProperties("carerelay.whatsapp")
public record WhatsAppProperties(
        @DefaultValue("SIMULATED") Mode mode,
        /* a patient is not looking at an app, so WhatsApp offers wait longer than inbox offers */
        @DefaultValue("15m") Duration offerWindow,
        /* no offers from quietFrom until quietTo, clinic time */
        @DefaultValue("21:00") LocalTime quietFrom,
        @DefaultValue("08:00") LocalTime quietTo,
        @DefaultValue("https://graph.facebook.com/v24.0") String apiBase,
        @DefaultValue("") String phoneNumberId,
        @DefaultValue("") String accessToken,
        @DefaultValue("") String appSecret,
        @DefaultValue("") String verifyToken) {

    public enum Mode { SIMULATED, CLOUD }
}
