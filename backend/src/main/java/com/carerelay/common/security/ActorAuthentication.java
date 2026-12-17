package com.carerelay.common.security;

import java.util.Collection;
import java.util.UUID;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** The Authentication placed in the SecurityContext for a request that carried a valid access token. */
public class ActorAuthentication extends AbstractAuthenticationToken {
    private final Actor actor;
    private final Jwt token;
    private final UUID sessionId;

    public ActorAuthentication(Actor actor, Jwt token, UUID sessionId, Collection<? extends GrantedAuthority> roles) {
        super(roles);
        this.actor = actor;
        this.token = token;
        this.sessionId = sessionId;
        setAuthenticated(true);
    }

    @Override public Actor getPrincipal() { return actor; }
    @Override public Jwt getCredentials() { return token; }
    @Override public String getName() { return actor.getName(); }

    public UUID sessionId() { return sessionId; }
}
