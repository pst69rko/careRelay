# ADR 0003: JWT access tokens and rotating refresh tokens replace server sessions

- Status: Accepted, 2026-12-17. Supersedes spec assumption A-27 (Spring Session JDBC).

## Context
Week 1 used server-side sessions stored in PostgreSQL (Spring Session JDBC) with a session cookie and CSRF tokens. That is secure and simple, but the project is also a learning and portfolio project that should show the stateless OAuth2 resource-server model used by most modern APIs, and allow a mobile client or a second service to verify callers without sharing a session store.

## Options
1. **Keep server sessions.** Instant revocation, small cookie, one database read per request. No token handling in the client.
2. **Long-lived JWT only.** Stateless, but a stolen token works until it expires, and logout cannot really end it.
3. **Short-lived JWT access token + rotating opaque refresh token**, plus a session id claim checked against a cached revocation table.
4. **External identity provider** (Keycloak, Auth0, Cognito) issuing tokens. Industry standard for larger systems, but another service to host and configure, and it hides the mechanics this project wants to show.

## Decision
Option 3, implemented with Spring Security's OAuth2 resource server and Spring's `JwtEncoder`:
- Access token: RS256 JWT, 15 minutes, claims `sub`, `sid`, `clinic_id`, `role`, profile ids, `iss`, `aud`, `jti`.
- Refresh token: 256-bit random, single use, stored as SHA-256, 7 days; session capped at 30 days.
- Refresh cookie `HttpOnly; SameSite=Strict; Path=/api/v1/session`; access token in memory only.
- Reuse of a used refresh token revokes the whole session (theft detection), with a 10-second grace window for two tabs racing.
- Every request checks that its `sid` is still active (Caffeine cache, 30 s, evicted on logout).

The API stays shaped so that option 4 can replace the token issuer later: the resource-server side only needs a different `JwtDecoder` (issuer URI and JWK Set).

## Consequences
- No HTTP session; any instance holding the public key can verify tokens.
- Logout and theft response take effect immediately on this instance; with several instances, within the 30-second cache window unless the cache is shared.
- The SPA handles tokens: keep the access token in memory, retry once after refresh on 401.
- Spring Session JDBC and its tables are removed (migration V3).
