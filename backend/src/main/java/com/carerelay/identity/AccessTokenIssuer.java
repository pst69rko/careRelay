package com.carerelay.identity;

import com.carerelay.common.security.Actor;
import com.carerelay.common.security.JwtClaims;
import com.carerelay.common.security.SecurityProperties;
import com.carerelay.common.time.ClinicTime;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/**
 * Mints short-lived access tokens (JWS, RS256). The claims are built with {@link JwtClaimsSet#builder()}
 * (Builder pattern). The token is self-contained: the API reads the caller's identity from it without a lookup.
 */
@Component
class AccessTokenIssuer {
    private final JwtEncoder encoder;
    private final ClinicTime time;
    private final SecurityProperties props;

    AccessTokenIssuer(JwtEncoder encoder, ClinicTime time, SecurityProperties props) {
        this.encoder = encoder;
        this.time = time;
        this.props = props;
    }

    record AccessToken(String value, Instant expiresAt) {}

    AccessToken issue(Actor actor, UUID sessionId) {
        Instant now = time.now();
        Instant exp = now.plus(props.accessTokenTtl());
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .id(UUID.randomUUID().toString())
                .issuer(props.issuer())
                .audience(List.of(props.audience()))
                .subject(actor.userId().toString())
                .issuedAt(now)
                .expiresAt(exp)
                .claim(JwtClaims.SESSION_ID, sessionId.toString())
                .claim(JwtClaims.ROLE, actor.role().name())
                .claim(JwtClaims.LOGIN, actor.login());
        if (actor.clinicId() != null) claims.claim(JwtClaims.CLINIC_ID, actor.clinicId().toString());
        if (actor.patientId() != null) claims.claim(JwtClaims.PATIENT_ID, actor.patientId().toString());
        if (actor.doctorId() != null) claims.claim(JwtClaims.DOCTOR_ID, actor.doctorId().toString());
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).type("JWT").build();
        String value = encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
        return new AccessToken(value, exp);
    }
}
