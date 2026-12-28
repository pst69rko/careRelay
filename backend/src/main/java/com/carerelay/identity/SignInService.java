package com.carerelay.identity;

import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.SecurityProperties;
import com.carerelay.common.time.ClinicTime;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Facade over the sign-in flow: password check, session, access token, refresh token.
 *
 * <pre>
 *   sign in   -> new session + access JWT (15 min) + refresh token (7 days, single use)
 *   refresh   -> old refresh token marked used, new pair issued in the same session (rotation)
 *   reuse     -> a used refresh token comes back: assume it was stolen, revoke the whole session
 *   sign out  -> session revoked; its access tokens fail the "sid" check at once
 * </pre>
 */
@Service
public class SignInService {
    private final AccountService accounts;
    private final AuthSessions sessions;
    private final RefreshTokens refreshTokens;
    private final AccessTokenIssuer accessTokens;
    private final DecisionEventWriter audit;
    private final ClinicTime time;
    private final SecurityProperties props;
    private final CareRelayProperties app;
    private final ClinicLookup clinics;

    SignInService(AccountService accounts, AuthSessions sessions, RefreshTokens refreshTokens,
                  AccessTokenIssuer accessTokens, DecisionEventWriter audit, ClinicTime time,
                  SecurityProperties props, CareRelayProperties app, ClinicLookup clinics) {
        this.app = app;
        this.clinics = clinics;
        this.accounts = accounts;
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.accessTokens = accessTokens;
        this.audit = audit;
        this.time = time;
        this.props = props;
    }

    public record TokenPair(Actor actor, UUID sessionId, String accessToken, Instant accessExpiresAt,
                            String refreshToken, Instant refreshExpiresAt) {}

    @Transactional
    public TokenPair signIn(UUID clinicId, String login, String password) {
        Actor actor = accounts.authenticate(clinicId, login, password); // own transaction: lockout counters
        checkAllowed(actor);
        UUID sessionId = sessions.open(actor.clinicId(), actor.userId());
        return pair(actor, sessionId);
    }

    /**
     * Rotates a refresh token. Runs with {@code noRollbackFor} so that revoking a session after token reuse is
     * committed even though the caller gets a 401.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair refresh(String presented) {
        if (presented == null || presented.isBlank()) throw sessionEnded();
        RefreshTokens.Stored t = refreshTokens.findForUpdate(presented).orElseThrow(SignInService::sessionEnded);
        Instant now = time.now();
        if (t.usedAt() != null) {
            if (t.usedAt().plus(props.refreshReuseGrace()).isAfter(now)) {
                // two tabs refreshed at the same moment; the other one already holds the new cookie
                throw sessionEnded();
            }
            sessions.revoke(t.sessionId(), "REFRESH_REUSE");
            audit.write(new DecisionEventWriter.Event(t.clinicId(), t.userId(), null, "AUTH_SESSION",
                    t.sessionId(), "REFRESH_TOKEN_REUSED", "ACTIVE", "REVOKED", "REFRESH_REUSE", Map.of()));
            throw sessionEnded();
        }
        if (!t.sessionActive() || !t.expiresAt().isAfter(now)) throw sessionEnded();
        // role, clinic and profile are re-read here, so a changed or disabled account takes effect at refresh
        Actor actor = accounts.loadActor(t.userId()).orElseThrow(SignInService::sessionEnded);
        checkAllowed(actor);
        refreshTokens.markUsed(t.id());
        return pair(actor, t.sessionId());
    }

    /** Checked after the password, so a stranger learns nothing about a clinic or the switch. */
    private void checkAllowed(Actor actor) {
        if (actor.isPatient() && !app.features().patientApp()) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.PATIENT_APP_OFF,
                    "Patients cannot sign in at the moment. Please call your clinic.");
        }
        if (actor.clinicId() != null && !clinics.active(actor.clinicId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.CLINIC_SUSPENDED,
                    "This clinic is suspended. Please contact CareRelay.");
        }
    }

    /** Suspending a clinic ends every session of its users at once. */
    @Transactional
    public void endSessionsOf(UUID clinicId) {
        sessions.revokeClinic(clinicId);
    }

    @Transactional
    public void signOut(UUID sessionId) {
        if (sessionId != null) sessions.revoke(sessionId, "LOGOUT");
    }

    private TokenPair pair(Actor actor, UUID sessionId) {
        AccessTokenIssuer.AccessToken access = accessTokens.issue(actor, sessionId);
        RefreshTokens.Issued refresh = refreshTokens.issue(sessionId);
        return new TokenPair(actor, sessionId, access.value(), access.expiresAt(), refresh.value(),
                refresh.expiresAt());
    }

    private static ApiException sessionEnded() {
        return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHENTICATED,
                "Your session has ended. Please sign in again.");
    }
}
