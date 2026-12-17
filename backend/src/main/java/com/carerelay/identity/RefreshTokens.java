package com.carerelay.identity;

import com.carerelay.common.security.SecurityProperties;
import com.carerelay.common.time.ClinicTime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Opaque refresh tokens. Only a SHA-256 hash is stored, so a database leak does not leak usable tokens.
 * Each token is single-use: refreshing marks it used and issues a successor in the same session (rotation).
 */
@Component
class RefreshTokens {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final SecurityProperties props;

    RefreshTokens(JdbcClient jdbc, ClinicTime time, SecurityProperties props) {
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
    }

    record Issued(String value, Instant expiresAt) {}

    /** What the database knows about a presented token, read with a row lock (SELECT ... FOR UPDATE). */
    record Stored(UUID id, UUID sessionId, UUID userId, UUID clinicId, Instant expiresAt, Instant usedAt,
                  boolean sessionActive) {}

    Issued issue(UUID sessionId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = time.now();
        Instant exp = now.plus(props.refreshTokenTtl());
        jdbc.sql("INSERT INTO refresh_token (session_id, token_hash, issued_at, expires_at) VALUES (?, ?, ?, ?)")
                .params(sessionId, hash(value), Timestamp.from(now), Timestamp.from(exp)).update();
        return new Issued(value, exp);
    }

    Optional<Stored> findForUpdate(String value) {
        return jdbc.sql("""
                SELECT t.id, t.session_id, s.user_id, s.clinic_id, t.expires_at, t.used_at,
                       (s.revoked_at IS NULL AND s.expires_at > ?) AS active
                FROM refresh_token t JOIN auth_session s ON s.id = t.session_id
                WHERE t.token_hash = ?
                FOR UPDATE OF t, s""")
                .params(Timestamp.from(time.now()), hash(value))
                .query((rs, n) -> new Stored(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getTimestamp(5).toInstant(),
                        rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant(), rs.getBoolean(7)))
                .optional();
    }

    void markUsed(UUID tokenId) {
        jdbc.sql("UPDATE refresh_token SET used_at = ? WHERE id = ?")
                .params(Timestamp.from(time.now()), tokenId).update();
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
