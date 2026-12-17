package com.carerelay.common.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Signing keys and the JWT encoder/decoder.
 *
 * <p>Tokens are signed with RS256 (an RSA private key) and checked with the matching public key. Asymmetric
 * signing means a second service could verify CareRelay tokens from the public JWK set alone
 * ({@code GET /.well-known/jwks.json}) without ever being able to mint one.
 *
 * <p>The decoder runs a chain of validators on every request: signature, expiry ("exp"/"nbf" against the
 * injected clock), issuer, audience, and finally "is the session still active?" so logout takes effect at once.
 */
@Configuration
public class JwtKeyConfig {
    private static final Logger log = LoggerFactory.getLogger(JwtKeyConfig.class);

    @Bean
    public RSAKey signingKey(SecurityProperties props) throws Exception {
        KeyPair pair = props.privateKey() == null || props.privateKey().isBlank()
                ? generate()
                : fromPem(props.privateKey());
        RSAPublicKey pub = (RSAPublicKey) pair.getPublic();
        return new RSAKey.Builder(pub)
                .privateKey(pair.getPrivate())
                .keyID(thumbprint(pub))
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .build();
    }

    @Bean
    public JWKSource<SecurityContext> jwkSource(RSAKey signingKey) {
        return new ImmutableJWKSet<>(new JWKSet(signingKey));
    }

    @Bean
    public JwtEncoder jwtEncoder(JWKSource<SecurityContext> jwkSource) {
        return new NimbusJwtEncoder(jwkSource);
    }

    @Bean
    public JwtDecoder jwtDecoder(RSAKey signingKey, SecurityProperties props, Clock clock,
                                 SessionRevocationCheck sessions) throws Exception {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(signingKey.toRSAPublicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        JwtTimestampValidator expiry = new JwtTimestampValidator(Duration.ofSeconds(30));
        expiry.setClock(clock);
        OAuth2TokenValidator<Jwt> audience = new JwtClaimValidator<List<String>>("aud",
                aud -> aud != null && aud.contains(props.audience()));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(List.of(
                expiry, new JwtIssuerValidator(props.issuer()), audience, sessionActive(sessions))));
        return decoder;
    }

    /** Custom validator: a token whose session was revoked (logout, refresh-token theft) is refused. */
    static OAuth2TokenValidator<Jwt> sessionActive(SessionRevocationCheck sessions) {
        OAuth2Error revoked = new OAuth2Error("invalid_token", "The session has ended. Please sign in again.", null);
        return jwt -> {
            String sid = jwt.getClaimAsString(JwtClaims.SESSION_ID);
            return sid != null && sessions.isActive(UUID.fromString(sid))
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(revoked);
        };
    }

    private static KeyPair generate() throws Exception {
        log.warn("carerelay.security.private-key is not set: generated a temporary RSA key. Access tokens stop "
                + "working at restart (refresh tokens still work). Set JWT_PRIVATE_KEY when running more than one instance.");
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    /** Reads a PKCS#8 PEM private key and derives its public half from the CRT parameters. */
    static KeyPair fromPem(String pem) throws Exception {
        String base64 = pem.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
        KeyFactory kf = KeyFactory.getInstance("RSA");
        RSAPrivateCrtKey priv = (RSAPrivateCrtKey) kf.generatePrivate(
                new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        RSAPublicKey pub = (RSAPublicKey) kf.generatePublic(
                new RSAPublicKeySpec(priv.getModulus(), priv.getPublicExponent()));
        return new KeyPair(pub, priv);
    }

    private static String thumbprint(RSAPublicKey pub) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(pub.getEncoded());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, 16);
    }
}
