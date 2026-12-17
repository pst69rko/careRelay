package com.carerelay.identity;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.Role;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final ClinicTime time;
    private final CareRelayProperties props;
    private final DecisionEventWriter audit;
    private final String dummyHash;

    public AccountService(JdbcClient jdbc, PasswordEncoder encoder, ClinicTime time, CareRelayProperties props,
                          DecisionEventWriter audit) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.time = time;
        this.props = props;
        this.audit = audit;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    public record Registered(UUID patientId, UUID userId, String alias) {}

    /** F01: the role is always PATIENT; nothing in the request can change it. */
    @Transactional
    public Registered registerPatient(UUID clinicId, String alias, String password) {
        UUID userId;
        try {
            userId = jdbc.sql("""
                    INSERT INTO user_account (clinic_id, login, password_hash, role)
                    VALUES (?, ?, ?, 'PATIENT') RETURNING id""")
                    .params(clinicId, alias, encoder.encode(password)).query(UUID.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ALIAS_TAKEN, "This alias is already taken.",
                    null, null, null);
        }
        UUID patientId;
        try {
            patientId = jdbc.sql("INSERT INTO patient (clinic_id, user_id, alias) VALUES (?, ?, ?) RETURNING id")
                    .params(clinicId, userId, alias).query(UUID.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ALIAS_TAKEN, "This alias is already taken.",
                    null, null, null);
        }
        audit.write(new DecisionEventWriter.Event(clinicId, userId, patientId, "PATIENT", patientId,
                "REGISTERED", null, "ACTIVE", null, Map.of()));
        return new Registered(patientId, userId, alias);
    }

    private record Account(UUID id, UUID clinicId, String login, String passwordHash, String role, boolean enabled,
                           int failedLogins, Instant lockedUntil) {}

    /**
     * F02: checks the password and applies the login-attempt limit (5 failures, then a 5-minute lock).
     * Runs in its own transaction so failed-attempt counters are saved even though the caller gets an error.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
    public Actor authenticate(UUID clinicId, String login, String password) {
        Optional<Account> found = jdbc.sql("""
                SELECT id, clinic_id, login, password_hash, role, enabled, failed_logins, locked_until
                FROM user_account WHERE clinic_id = ? AND lower(login) = lower(?) FOR UPDATE""")
                .params(clinicId, login)
                .query((rs, n) -> new Account(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getString(3), rs.getString(4), rs.getString(5), rs.getBoolean(6), rs.getInt(7),
                        rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toInstant()))
                .optional();
        Instant now = time.now();
        if (found.isEmpty()) {
            encoder.matches(password, dummyHash); // similar timing whether or not the login exists
            throw loginFailed();
        }
        Account a = found.get();
        if (a.lockedUntil() != null && now.isBefore(a.lockedUntil())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.RATE_LIMITED,
                    "Too many failed attempts. Try again in a few minutes.", null, "WAIT", null);
        }
        if (!a.enabled() || !encoder.matches(password, a.passwordHash())) {
            int failures = a.failedLogins() + 1;
            boolean lock = failures >= props.rateLimits().loginFailures();
            jdbc.sql("UPDATE user_account SET failed_logins = ?, locked_until = ?, updated_at = now() WHERE id = ?")
                    .params(lock ? 0 : failures,
                            lock ? Timestamp.from(now.plus(props.rateLimits().loginLock())) : null, a.id())
                    .update();
            throw loginFailed();
        }
        jdbc.sql("UPDATE user_account SET failed_logins = 0, locked_until = NULL WHERE id = ?").param(a.id()).update();
        return loadActor(a.id()).orElseThrow(AccountService::loginFailed);
    }

    public Optional<Actor> loadActor(UUID userId) {
        return jdbc.sql("""
                SELECT u.id, u.clinic_id, u.role, u.login, p.id AS patient_id, d.id AS doctor_id
                FROM user_account u
                LEFT JOIN patient p ON p.user_id = u.id
                LEFT JOIN doctor d ON d.user_id = u.id
                WHERE u.id = ? AND u.enabled""")
                .param(userId)
                .query((rs, n) -> new Actor(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        Role.valueOf(rs.getString(3)), rs.getString(4), rs.getObject(5, UUID.class),
                        rs.getObject(6, UUID.class)))
                .optional();
    }

    private static ApiException loginFailed() {
        return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.LOGIN_FAILED, "Alias or password is not correct.");
    }
}
