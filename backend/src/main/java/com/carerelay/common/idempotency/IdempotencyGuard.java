package com.carerelay.common.idempotency;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Idempotency-Key handling (spec 14.3 and 15.2, "request replay contract").
 *
 * <ol>
 *   <li>Claim the key by inserting a request_result row, <b>in the same transaction</b> as the business change.
 *       A concurrent duplicate blocks on the unique index until the first commits, then sees its stored result.</li>
 *   <li>Same key and same body: return the stored status and body (no second booking, no second event).</li>
 *   <li>Same key, different body: 409 KEY_REUSED.</li>
 *   <li>If the business change fails, the claim rolls back with it, so the client may simply retry.</li>
 * </ol>
 * Deadlocks and lock timeouts are retried at most twice with jitter (spec 14.3).
 */
@Component
public class IdempotencyGuard {
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final ClinicTime time;
    private final CareRelayProperties props;

    public IdempotencyGuard(JdbcClient jdbc, TransactionTemplate tx, JsonMapper json, ClinicTime time,
                            CareRelayProperties props) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.time = time;
        this.props = props;
    }

    /**
     * Runs {@code action} once per (actor, command, key). {@code key} may be null for callers that have no replay
     * needs (then the action simply runs in a transaction).
     */
    public ResponseEntity<Object> execute(Actor actor, String command, String key, UUID targetId, Object request,
                                          Supplier<ResponseEntity<?>> action) {
        String hash = hash(command + "|" + targetId + "|" + json.writeValueAsString(request));
        for (int attempt = 0; ; attempt++) {
            try {
                return tx.execute(s -> runOnce(actor, command, key, targetId, hash, action));
            } catch (PessimisticLockingFailureException e) {
                if (attempt >= 2) throw e;
                sleepJitter(attempt);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<Object> runOnce(Actor actor, String command, String key, UUID targetId, String hash,
                                           Supplier<ResponseEntity<?>> action) {
        if (key == null || key.isBlank()) {
            return (ResponseEntity<Object>) action.get();
        }
        if (key.length() > 100) throw ApiException.invalid("Idempotency-Key", "must be at most 100 characters");
        Optional<UUID> claimed = jdbc.sql("""
                INSERT INTO request_result (clinic_id, actor_id, command, request_key, target_id, request_hash, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (actor_id, command, request_key) DO NOTHING RETURNING id""")
                .params(actor.clinicId(), actor.userId(), command, key, targetId, hash,
                        Timestamp.from(time.now().plus(props.requestResultTtl())))
                .query(UUID.class).optional();
        if (claimed.isEmpty()) {
            return replay(actor, command, key, hash);
        }
        ResponseEntity<?> result = action.get();
        jdbc.sql("UPDATE request_result SET status_code = ?, response_body = CAST(? AS jsonb) WHERE id = ?")
                .params(result.getStatusCode().value(),
                        result.getBody() == null ? null : json.writeValueAsString(result.getBody()), claimed.get())
                .update();
        return (ResponseEntity<Object>) result;
    }

    private ResponseEntity<Object> replay(Actor actor, String command, String key, String hash) {
        record Stored(String hash, Integer status, String body) {}
        Stored s = jdbc.sql("""
                SELECT request_hash, status_code, response_body::text FROM request_result
                WHERE actor_id = ? AND command = ? AND request_key = ?""")
                .params(actor.userId(), command, key)
                .query((rs, n) -> new Stored(rs.getString(1), (Integer) rs.getObject(2), rs.getString(3)))
                .single();
        if (!s.hash().equals(hash)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.KEY_REUSED,
                    "This request key was already used for a different request.");
        }
        if (s.status() == null) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.REQUEST_IN_PROGRESS,
                    "The same request is still being processed. Try again in a moment.");
        }
        JsonNode body = s.body() == null ? null : json.readTree(s.body());
        return ResponseEntity.status(s.status()).header("Idempotent-Replay", "true").body(body);
    }

    static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void sleepJitter(int attempt) {
        try {
            Thread.sleep(20L + (long) (Math.random() * 50 * (attempt + 1)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
