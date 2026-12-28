package com.carerelay.identity;

import com.carerelay.common.CacheConfig;
import com.carerelay.common.security.SecurityProperties;
import com.carerelay.common.security.SessionRevocationCheck;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * One row per sign-in (per device). Access tokens carry its id as the "sid" claim.
 *
 * <p>Adapter for the {@link SessionRevocationCheck} port. Every authenticated request asks {@link #isActive};
 * the answer is cached for a few seconds (Caffeine, see application.yml) so the database is not hit on each call,
 * and {@link #revoke} evicts the entry so logout is effective on the next request.
 */
@Component
class AuthSessions implements SessionRevocationCheck {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final SecurityProperties props;

    AuthSessions(JdbcClient jdbc, ClinicTime time, SecurityProperties props) {
        this.jdbc = jdbc;
        this.time = time;
        this.props = props;
    }

    UUID open(UUID clinicId, UUID userId) {
        Instant now = time.now();
        return jdbc.sql("""
                INSERT INTO auth_session (clinic_id, user_id, created_at, expires_at)
                VALUES (?, ?, ?, ?) RETURNING id""")
                .params(clinicId, userId, Timestamp.from(now), Timestamp.from(now.plus(props.sessionMaxAge())))
                .query(UUID.class).single();
    }

    @Override
    @Cacheable(CacheConfig.ACTIVE_SESSIONS)
    public boolean isActive(UUID sessionId) {
        return jdbc.sql("SELECT count(*) FROM auth_session WHERE id = ? AND revoked_at IS NULL AND expires_at > ?")
                .params(sessionId, Timestamp.from(time.now())).query(Long.class).single() > 0;
    }

    @CacheEvict(cacheNames = CacheConfig.ACTIVE_SESSIONS, allEntries = true)
    public void revokeClinic(UUID clinicId) {
        jdbc.sql("UPDATE auth_session SET revoked_at = ?, revoke_reason = 'ADMIN' WHERE clinic_id = ? AND revoked_at IS NULL")
                .params(Timestamp.from(time.now()), clinicId).update();
    }

    @CacheEvict(cacheNames = CacheConfig.ACTIVE_SESSIONS, key = "#sessionId") // key = the id only, not (id, reason)
    public void revoke(UUID sessionId, String reason) {
        jdbc.sql("UPDATE auth_session SET revoked_at = ?, revoke_reason = ? WHERE id = ? AND revoked_at IS NULL")
                .params(Timestamp.from(time.now()), reason, sessionId).update();
    }
}
