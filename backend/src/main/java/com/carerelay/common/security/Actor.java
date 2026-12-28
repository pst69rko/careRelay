package com.carerelay.common.security;

import org.springframework.security.core.AuthenticatedPrincipal;

import java.util.UUID;

/**
 * The signed-in user. {@code clinicId} is null only for a platform administrator. Rebuilt on every request from the claims of a verified JWT access token
 * ({@link ActorJwtConverter}), so no database lookup is needed to know who is calling. Clinic, role and identity
 * always come from here, never from a request body (spec section 3).
 */
public record Actor(UUID userId, UUID clinicId, Role role, String login, UUID patientId, UUID doctorId)
        implements AuthenticatedPrincipal {

    /** Principal name: the user id, which is also the token's "sub" claim. */
    @Override
    public String getName() { return userId.toString(); }

    public boolean isAdmin() { return role == Role.ADMIN; }
    public boolean isDoctor() { return role == Role.DOCTOR; }
    public boolean isPlatformAdmin() { return role == Role.PLATFORM_ADMIN; }
    public boolean isPatient() { return role == Role.PATIENT; }
}
