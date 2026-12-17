-- Sign-in moves from server-side HTTP sessions (Spring Session JDBC, A-27) to JWT access tokens plus
-- rotating refresh tokens. See docs/architecture/adr/0003-jwt-access-and-refresh-tokens.md.
DROP TABLE IF EXISTS SPRING_SESSION_ATTRIBUTES;
DROP TABLE IF EXISTS SPRING_SESSION;

-- One sign-in on one device. Access tokens carry its id as the "sid" claim; revoking it ends them all.
CREATE TABLE auth_session (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  user_id uuid NOT NULL REFERENCES user_account(id),
  created_at timestamptz NOT NULL,
  expires_at timestamptz NOT NULL,                 -- absolute limit, however often it is refreshed
  revoked_at timestamptz,
  revoke_reason text CHECK (revoke_reason IN ('LOGOUT', 'REFRESH_REUSE', 'ADMIN')),
  CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL))
);
CREATE INDEX auth_session_user_idx ON auth_session (user_id) WHERE revoked_at IS NULL;

-- Single-use refresh tokens; only the SHA-256 hash is stored.
CREATE TABLE refresh_token (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  session_id uuid NOT NULL REFERENCES auth_session(id) ON DELETE CASCADE,
  token_hash char(64) NOT NULL UNIQUE,
  issued_at timestamptz NOT NULL,
  expires_at timestamptz NOT NULL,
  used_at timestamptz                              -- set on rotation; a second use means theft
);
CREATE INDEX refresh_token_session_idx ON refresh_token (session_id);
