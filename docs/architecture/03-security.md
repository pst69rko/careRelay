# Security design: Spring Security, OAuth2 resource server and JWT

CareRelay signs users in with a password once, then proves identity on every API call with a **short-lived JWT access token**. A **rotating refresh token** in an HttpOnly cookie gets a new access token when the old one expires. The API is a stateless **OAuth2 resource server**: it never creates an HTTP session ([ADR 0003](adr/0003-jwt-access-and-refresh-tokens.md)).

## 1. Tokens at a glance

| | Access token | Refresh token |
|---|---|---|
| Format | JWT (JWS), signed RS256 | 256 random bits, base64url, opaque |
| Lifetime | 15 minutes | 7 days, single use; session capped at 30 days |
| Where the browser keeps it | JavaScript memory only | `CR_REFRESH` cookie: `HttpOnly`, `SameSite=Strict`, `Secure` in production, `Path=/api/v1/session` |
| Sent on | Every API call, `Authorization: Bearer ...` | Only `POST /api/v1/session/refresh` |
| Stored on the server | Not at all (self-contained) | SHA-256 hash in `refresh_token` |
| Revocation | `sid` claim checked against `auth_session` (cached 30 s, evicted on logout) | Marked used on rotation; session revoked on reuse |

## 2. What is inside an access token

```json
{
  "header":  { "alg": "RS256", "typ": "JWT" },
  "payload": {
    "iss": "carerelay",
    "aud": ["carerelay-api"],
    "sub": "6f1c...-user-id",
    "iat": 1813205400,
    "exp": 1813206300,
    "jti": "random-uuid",
    "sid": "auth-session-id",
    "clinic_id": "tenant-id",
    "role": "PATIENT",
    "login": "P001",
    "patient_id": "profile-id"
  }
}
```

A JWT is `base64url(header).base64url(payload).signature`. Anyone can **read** the payload (it is not encrypted), so it holds ids and a role, never a name, phone number or health detail. Nobody without the private key can **change** it: editing `"role":"PATIENT"` to `"ADMIN"` breaks the signature, and the T01 test `aValidAccessTokenIsRequiredAndLogoutEndsIt` proves the API answers 401.

## 3. Request pipeline

```mermaid
flowchart LR
    req["HTTP request"] --> trace["TraceIdFilter<br/>X-Trace-Id"]
    trace --> csrf["CsrfFilter<br/>only POST /session and /session/refresh"]
    csrf --> bearer["BearerTokenAuthenticationFilter<br/>reads Authorization header"]
    bearer --> dec["JwtDecoder (Nimbus)<br/>1 signature RS256<br/>2 exp / nbf, 30 s skew, injected Clock<br/>3 iss = carerelay<br/>4 aud contains carerelay-api<br/>5 sid still active"]
    dec --> conv["ActorJwtConverter<br/>claims to Actor + ROLE_x"]
    conv --> authz["AuthorizationFilter<br/>URL rules"]
    authz --> mvc["Controller<br/>@PreAuthorize role rules"]
    mvc --> svc["Service<br/>ownership + clinic checks, 404"]
```

Three layers of authorisation, each catching what the previous cannot:

1. **URL rules** in `SecurityConfig`: which paths need any valid token.
2. **Role rules** with `@PreAuthorize("hasRole('ADMIN')")` on controller methods (method security). A wrong role gets 403.
3. **Ownership rules** in services: a patient may only see their own visits and everyone only sees their own clinic. Someone else's record gets 404 so its existence is not revealed.

## 4. Refresh token rotation and theft detection

```mermaid
stateDiagram-v2
    direction LR
    [*] --> Unused: issued at sign-in or refresh
    Unused --> Used: presented once, successor issued
    Used --> SessionRevoked: presented again (more than 10 s later)
    Used --> Used: presented again within 10 s (two tabs raced), 401 only
    Unused --> Dead: expired, or session revoked
```

If an attacker copies a refresh token and uses it, the real user's next refresh presents a token that is already used (or vice versa). The server cannot tell who is who, so it revokes the whole session: both parties must sign in again, and the event is written to `decision_event` as `REFRESH_TOKEN_REUSED`. This is the approach recommended by the OAuth 2.0 Security Best Current Practice (RFC 9700).

## 5. CSRF and XSS

- **CSRF** works by making the browser send a cookie automatically. Bearer tokens are added by our JavaScript, never automatically, so bearer-authenticated calls are not exposed to CSRF and do not need a CSRF token.
- The refresh cookie **is** sent automatically, so the two endpoints that read it (`POST /session`, `POST /session/refresh`) keep Spring Security's double-submit check: the SPA copies the `XSRF-TOKEN` cookie into the `X-XSRF-TOKEN` header, which a page on another site cannot read. `SameSite=Strict` is a second guard.
- **XSS** is the bigger risk for tokens. The access token lives only in memory (not `localStorage`), so a script cannot pull it out of storage, and it expires in 15 minutes. The refresh token is `HttpOnly`, so script cannot read it at all. React escapes output by default; no `dangerouslySetInnerHTML` is used.

## 6. Keys

- RS256 uses an RSA key pair. The private key signs; the public key verifies and is published at `GET /.well-known/jwks.json` (a JWK Set, RFC 7517) with a `kid` derived from the key's SHA-256 thumbprint.
- Production sets `JWT_PRIVATE_KEY` (PKCS#8 PEM). Locally and in tests a fresh key pair is generated at start-up. With one instance that only means access tokens die on restart; the SPA silently refreshes, because refresh tokens are in the database.
- Generate a key: `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048`.
- Rotation (later): publish the new public key in the JWK Set first, start signing with it, keep the old key for 15 minutes, then remove it.

## 7. Other controls

| Threat | Control |
|---|---|
| Password guessing | 5 failures lock the account for 5 minutes; constant-time comparison against a dummy hash for unknown logins |
| Password leak | `DelegatingPasswordEncoder` (BCrypt today, upgradable to Argon2 without a migration) |
| Privilege escalation at registration | The role is fixed to PATIENT in SQL; a `role` field in the body is ignored |
| Stale permissions | Role and clinic are re-read from the database on every refresh, so a disabled or changed account takes effect within 15 minutes |
| Token replay after logout | `sid` validator; cache evicted on logout |
| Cross-tenant access | `clinic_id` from the token on every query, and row-level security in PostgreSQL behind it ([ADR 0010](adr/0010-tenant-row-security.md)) |
| Forged WhatsApp webhook | HMAC-SHA256 signature over the raw body, compared in constant time; replays act once |
| Guessing a clinic request link | 256 random bits, only the SHA-256 hash stored, with an expiry |
| Scraping or flooding public pages | Token bucket per address: 120 reads a minute, 20 writes an hour |
| Reading patient records without a trace | Opening a patient's record is written to `decision_event`; a doctor sees only their own visits with the patient |
| A platform administrator reading patients | The role belongs to no clinic and has no patient endpoint |
| Leaking tokens through caches | `Cache-Control: no-store` on token responses |

## 8. Optional next step: Google sign-in (OAuth2 Client)

Spring Security's OAuth2 Client can add "Sign in with Google" for staff: the authorization-code flow with PKCE runs on the server, the Google ID token is verified, the email is matched to a `user_account`, and CareRelay then issues its **own** access and refresh tokens exactly as above. The rest of the API does not change, because it only ever trusts CareRelay-signed tokens.
