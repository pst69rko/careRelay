package com.carerelay.common.security;

import java.util.List;
import java.util.UUID;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/**
 * Adapter from a verified {@link Jwt} to our own {@link ActorAuthentication}. Spring's resource server calls it
 * after the signature and the validators have passed. The role claim becomes the authority ROLE_x, which is
 * what {@code @PreAuthorize("hasRole('ADMIN')")} checks.
 */
public class ActorJwtConverter implements Converter<Jwt, ActorAuthentication> {

    private final boolean patientApp;

    /** @param patientApp false refuses every patient token, also ones issued before the switch was turned off */
    public ActorJwtConverter(boolean patientApp) {
        this.patientApp = patientApp;
    }

    @Override
    public ActorAuthentication convert(Jwt jwt) {
        Role role = Role.valueOf(jwt.getClaimAsString(JwtClaims.ROLE));
        if (role == Role.PATIENT && !patientApp) throw new InvalidBearerTokenException("The patient app is switched off");
        Actor actor = new Actor(
                UUID.fromString(jwt.getSubject()),
                uuid(jwt, JwtClaims.CLINIC_ID),
                role,
                jwt.getClaimAsString(JwtClaims.LOGIN),
                uuid(jwt, JwtClaims.PATIENT_ID),
                uuid(jwt, JwtClaims.DOCTOR_ID));
        return new ActorAuthentication(actor, jwt, uuid(jwt, JwtClaims.SESSION_ID),
                List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
    }

    private static UUID uuid(Jwt jwt, String claim) {
        String v = jwt.getClaimAsString(claim);
        return v == null ? null : UUID.fromString(v);
    }
}
