package com.carerelay.common.security;

/**
 * Names of the claims inside a CareRelay access token. "sub", "iss", "aud", "iat", "exp" and "jti" are the
 * registered claims from RFC 7519; the rest are private claims that carry the {@link Actor}.
 */
public final class JwtClaims {
    private JwtClaims() {}

    public static final String CLINIC_ID = "clinic_id";
    public static final String ROLE = "role";
    public static final String LOGIN = "login";
    public static final String PATIENT_ID = "patient_id";
    public static final String DOCTOR_ID = "doctor_id";
    /** The sign-in session (one per device) the token belongs to; logout revokes it. */
    public static final String SESSION_ID = "sid";
}
