package com.carerelay.common.security;

import java.util.UUID;

/**
 * Port (hexagonal architecture): the security layer asks "is this sign-in session still active?" without
 * knowing where sessions are stored. The identity module provides the adapter. This keeps {@code common}
 * free of any dependency on a business module (dependency inversion).
 */
public interface SessionRevocationCheck {
    boolean isActive(UUID sessionId);
}
