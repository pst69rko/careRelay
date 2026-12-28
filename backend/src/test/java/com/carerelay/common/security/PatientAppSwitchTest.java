package com.carerelay.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/** A token issued to a patient before the switch was turned off stops working; staff tokens go on. */
class PatientAppSwitchTest {

    @Test
    void oldPatientTokensAreRefusedOnlyWhenTheAppIsOff() {
        assertThat(new ActorJwtConverter(true).convert(token(Role.PATIENT))).isNotNull();
        assertThat(new ActorJwtConverter(false).convert(token(Role.ADMIN))).isNotNull();
        assertThatThrownBy(() -> new ActorJwtConverter(false).convert(token(Role.PATIENT)))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    private static Jwt token(Role role) {
        return Jwt.withTokenValue("t").header("alg", "RS256").subject(UUID.randomUUID().toString())
                .claim(JwtClaims.SESSION_ID, UUID.randomUUID().toString())
                .claim(JwtClaims.CLINIC_ID, UUID.randomUUID().toString())
                .claim(JwtClaims.PATIENT_ID, UUID.randomUUID().toString())
                .claim(JwtClaims.LOGIN, "x").claim(JwtClaims.ROLE, role.name()).build();
    }
}
