package com.carerelay.common.security;

import java.io.Serializable;
import java.util.UUID;
import org.springframework.security.core.AuthenticatedPrincipal;

/**
 * The signed-in user, stored in the server-side session. Clinic, role and identity always come from here,
 * never from a request body (spec section 3).
 */
public record Actor(UUID userId, UUID clinicId, Role role, String login, UUID patientId, UUID doctorId)
        implements Serializable, AuthenticatedPrincipal {

    /** Session principal name: the user id (fits Spring Session's indexed column). */
    @Override
    public String getName() { return userId.toString(); }

    public boolean isAdmin() { return role == Role.ADMIN; }
    public boolean isDoctor() { return role == Role.DOCTOR; }
    public boolean isPatient() { return role == Role.PATIENT; }
}
