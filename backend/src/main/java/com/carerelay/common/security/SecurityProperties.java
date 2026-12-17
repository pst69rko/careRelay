package com.carerelay.common.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Token settings, bound from {@code carerelay.security.*} (type-safe configuration properties).
 *
 * @param issuer          value of the "iss" claim; tokens from any other issuer are rejected
 * @param audience        value of the "aud" claim; tokens meant for another API are rejected
 * @param accessTokenTtl  how long a JWT access token is valid; short, because it cannot be recalled
 * @param refreshTokenTtl how long one refresh token is valid; each refresh rotates it (sliding window)
 * @param sessionMaxAge   absolute limit of one sign-in session, however often it is refreshed
 * @param refreshReuseGrace a used refresh token presented again within this window is treated as a race
 *                          between two tabs, not as theft
 * @param privateKey      RSA private key (PKCS#8 PEM). Empty = a new key pair is generated at start-up
 * @param cookieSecure    send the refresh cookie over HTTPS only (true in production)
 */
@ConfigurationProperties("carerelay.security")
public record SecurityProperties(
        @DefaultValue("carerelay") String issuer,
        @DefaultValue("carerelay-api") String audience,
        @DefaultValue("15m") Duration accessTokenTtl,
        @DefaultValue("7d") Duration refreshTokenTtl,
        @DefaultValue("30d") Duration sessionMaxAge,
        @DefaultValue("10s") Duration refreshReuseGrace,
        String privateKey,
        @DefaultValue("false") boolean cookieSecure) {

    public static final String REFRESH_COOKIE = "CR_REFRESH";
    public static final String REFRESH_COOKIE_PATH = "/api/v1/session";
}
